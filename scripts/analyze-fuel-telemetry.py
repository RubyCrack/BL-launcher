#!/usr/bin/env python3
"""Summarise passive fuel telemetry and GPS evidence from a CAN log."""

import argparse
import bisect
import collections
import math
import pathlib
import re


EVENT = re.compile(r"(?:\+(\d+)ms(?: queueDelayMs=\d+)? )?(PSA_TRIP_SAMPLE|PSA_TRIP|CALLBACK_DASHBOARD|GPS_SAMPLE|GPS_RATE_SUMMARY) (.*)")
WALL_TIME = re.compile(r"^(\d{2}):(\d{2}):(\d{2})\.(\d{3}) ")
FIELD = re.compile(r"(?:^|(?<=\s))(\w+)=(\S+)")
LEGACY_DASHBOARD_FIELDS = {
    "odo": "trip1Km",
    "avgFuel": "avgFuelSample",
    "instFuel": "instFuelSample",
    "speed": "speedKmh",
}
INT_MIN_VALUE = str(-(2**31))


def read_events(path):
    trips = []
    fuel_samples = []
    gps = []
    gps_rate_summaries = 0
    wall_day_offset_ms = 0
    previous_wall_ms = None
    fuel_contract = {}
    session = 0
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        if re.search(r"\bSESSION_START\b", line):
            session += 1
            fuel_contract = {}
            wall_day_offset_ms = 0
            previous_wall_ms = None
            continue
        if " FUEL_CONTRACT " in line:
            fuel_contract = dict(FIELD.findall(line.split(" FUEL_CONTRACT ", 1)[1]))
            continue
        event = EVENT.search(line)
        if event is None:
            continue
        fields = {**fuel_contract, **dict(FIELD.findall(event.group(3))), "_session": session}
        event_type = event.group(2)
        # Prefer the monotonic sample clock. Old logs have a session-relative
        # +Nms prefix; the earliest log has only a wall clock timestamp.
        if "sampleElapsedMs" in fields:
            elapsed_ms = int(fields["sampleElapsedMs"])
        elif event.group(1) is not None:
            elapsed_ms = int(event.group(1))
        else:
            clock = WALL_TIME.match(line)
            if clock is None:
                continue
            hour, minute, second, millisecond = map(int, clock.groups())
            wall_ms = ((hour * 60 + minute) * 60 + second) * 1000 + millisecond
            if previous_wall_ms is not None and previous_wall_ms - wall_ms > 12 * 60 * 60 * 1000:
                wall_day_offset_ms += 24 * 60 * 60 * 1000
            previous_wall_ms = wall_ms
            elapsed_ms = wall_day_offset_ms + wall_ms
        if event_type == "CALLBACK_DASHBOARD":
            fields = {
                LEGACY_DASHBOARD_FIELDS.get(key, key): value
                for key, value in fields.items()
            }
            if fields.get("speedKmh") == INT_MIN_VALUE:
                fields["speedKmh"] = "--"
            fields["_source"] = event_type
            trips.append((elapsed_ms, fields))
        elif event_type == "PSA_TRIP":
            # Earlier PSA_TRIP logs predate the explicit sample fields and
            # speed marker; keep their raw fuel values visible in the audit.
            if "avgFuel" in fields:
                fields.setdefault("avgFuelSample", fields["avgFuel"])
            if "instFuel" in fields:
                fields.setdefault("instFuelSample", fields["instFuel"])
            fields["_source"] = event_type
            trips.append((elapsed_ms, fields))
        elif event_type == "PSA_TRIP_SAMPLE":
            fields["_source"] = event_type
            fuel_samples.append((elapsed_ms, fields))
        elif event_type == "GPS_RATE_SUMMARY":
            # This is a window summary, not a timestamped speed sample.
            gps_rate_summaries += 1
        elif fields.get("speedKmh") not in (None, "--"):
            try:
                speed = float(fields["speedKmh"])
                if math.isfinite(speed) and speed >= 0:
                    gps.append((elapsed_ms, speed, fields))
            except ValueError:
                pass
    return trips, fuel_samples, sorted(gps, key=lambda item: item[0]), gps_rate_summaries


def nearest_gps(gps, times, elapsed_ms, max_delta_ms):
    index = bisect.bisect_left(times, elapsed_ms)
    candidates = [gps[i] for i in (index - 1, index) if 0 <= i < len(gps)]
    if not candidates:
        return None
    nearest = min(candidates, key=lambda item: abs(item[0] - elapsed_ms))
    return nearest if abs(nearest[0] - elapsed_ms) <= max_delta_ms else None


def estimated_consumption(pairs):
    """Integrate only covered moving intervals; never bridge missing/invalid samples."""
    totals = {}
    previous = None
    for at_ms, fields, fix in pairs:
        key = (fields.get("_session", 0), fields.get("_source", "PSA_TRIP_SAMPLE"))
        try:
            consumption = float(fields.get("instFuelSample", "nan"))
            speed = float(fix[1]) if fix is not None else float("nan")
        except (ValueError, TypeError):
            consumption = speed = float("nan")
        valid = (fields.get("fuelUnit") == "L/100km" and
                 math.isfinite(consumption) and 0 <= consumption <= 6553.4 and
                 math.isfinite(speed) and speed >= 0 and fix is not None and
                 fix[2].get("_session", 0) == key[0])
        if not valid:
            previous = None
            continue
        if previous is not None:
            old_ms, old_key, old_consumption, old_speed = previous
            elapsed = at_ms - old_ms
            if old_key == key and 0 < elapsed <= 5000:
                hours = elapsed / 3_600_000
                distance = (old_speed + speed) / 2 * hours
                if distance > 0:
                    liters = (old_consumption * old_speed + consumption * speed) / 2 * hours / 100
                    covered_km, covered_liters = totals.get(key, (0.0, 0.0))
                    totals[key] = (covered_km + distance, covered_liters + liters)
        previous = (at_ms, key, consumption, speed)
    return [(key, distance, liters, 100 * liters / distance)
            for key, (distance, liters) in totals.items()]


def summarize(trips, fuel_samples, gps, max_delta_ms, gps_rate_summaries=0):
    def reported_count(rows, field):
        return sum(int(fields.get(field, "0")) for _, fields in rows)

    def gaps(rows):
        times = sorted(elapsed_ms for elapsed_ms, _ in rows)
        return [later - earlier for earlier, later in zip(times, times[1:])]

    def quality_status(value, maximum):
        if value in (None, "--"):
            return "unknown"
        try:
            measured = float(value)
        except ValueError:
            return "invalid"
        return "valid" if math.isfinite(measured) and 0 <= measured <= maximum else "invalid"

    gps_total = len(gps)
    quality_counts = collections.Counter()
    usable_gps = []
    verified_fixes = []
    for sample in gps:
        age_status = quality_status(sample[2].get("fixAgeMs"), 2000)
        accuracy_status = quality_status(sample[2].get("accuracyM"), 30)
        provider = sample[2].get("provider")
        quality_counts[f"age_{age_status}"] += 1
        quality_counts[f"accuracy_{accuracy_status}"] += 1
        quality_counts[f"provider_{provider or 'unknown'}"] += 1
        if age_status != "invalid" and accuracy_status != "invalid":
            usable_gps.append(sample)
        if age_status == "valid" and accuracy_status == "valid" and provider == "gps":
            try:
                fix_ms = int(sample[2].get("fixElapsedMs", "--"))
                if fix_ms >= 0:
                    verified_fixes.append((fix_ms, sample[1], sample[2]))
            except ValueError:
                quality_counts["fix_clock_missing"] += 1
    gps = usable_gps
    times = [sample[0] for sample in gps]
    verified_fixes.sort(key=lambda sample: sample[0])
    fixes_by_session = collections.defaultdict(list)
    for sample in verified_fixes:
        fixes_by_session[sample[2].get("_session", 0)].append(sample)
    fix_times_by_session = {session: [sample[0] for sample in samples]
                            for session, samples in fixes_by_session.items()}
    observations = fuel_samples if fuel_samples else [row for row in trips if "instFuelSample" in row[1]]
    paired = []
    verified_pairs = []
    estimate_pairs = []
    for elapsed_ms, fields in observations:
        sample = nearest_gps(gps, times, elapsed_ms, max_delta_ms)
        if sample is not None:
            paired.append((elapsed_ms, fields, sample))
        session = fields.get("_session", 0)
        verified = nearest_gps(fixes_by_session[session], fix_times_by_session.get(session, []), elapsed_ms, max_delta_ms)
        estimate_pairs.append((elapsed_ms, fields, verified))
        if verified is not None:
            verified_pairs.append((elapsed_ms, fields, verified))

    valid_fuel = []
    for _, fields in observations:
        try:
            value = float(fields.get("instFuelSample", "nan"))
            if 0 <= value < float("inf"):
                valid_fuel.append(value)
        except ValueError:
            pass

    moving = [row for row in paired if row[2][1] >= 30.0]
    suppressed = sum(int(fields.get("suppressed", "0")) for _, fields in trips)
    reports_suppressed = any("suppressed" in fields for _, fields in trips)
    source_counts = collections.Counter(fields.get("_source", "PSA_TRIP") for _, fields in trips)
    print(f"Logged PSA_TRIP events: {source_counts['PSA_TRIP']}")
    print(f"Logged PSA_TRIP_SAMPLE events: {len(fuel_samples)}")
    if fuel_samples:
        sample_gaps = gaps(fuel_samples)
        print(f"Sample gate skipped CAN callbacks: {reported_count(fuel_samples, 'callbacksSuppressed')}")
        print(f"Fuel sample gaps >3000 ms: {sum(gap > 3000 for gap in sample_gaps)}; max: {max(sample_gaps, default=0)} ms")
    if source_counts["CALLBACK_DASHBOARD"]:
        print(f"Logged CALLBACK_DASHBOARD events: {source_counts['CALLBACK_DASHBOARD']}")
    print(f"Reported suppressed CAN callbacks: {suppressed if reports_suppressed else 'not logged'}")
    print(f"Fuel observations used for pairing: {'PSA_TRIP_SAMPLE' if fuel_samples else 'trip state fallback'}")
    print(
        f"GPS_SAMPLE with speed: {gps_total}; retained for exploratory pairing: {len(gps)}; "
        f"quality/timing-verified GPS: {len(verified_fixes)}"
    )
    gps_gaps = gaps([(elapsed_ms, fields) for elapsed_ms, _, fields in gps])
    print(f"GPS gaps >3000 ms: {sum(gap > 3000 for gap in gps_gaps)}; max: {max(gps_gaps, default=0)} ms")
    print(f"GPS_RATE_SUMMARY windows (not paired): {gps_rate_summaries}")
    print(
        "GPS quality: "
        f"age unknown={quality_counts['age_unknown']} invalid={quality_counts['age_invalid']}; "
        f"accuracy unknown={quality_counts['accuracy_unknown']} invalid={quality_counts['accuracy_invalid']}"
    )
    print(
        f"GPS provider: gps={quality_counts['provider_gps']} "
        f"network={quality_counts['provider_network']} "
        f"unknown={quality_counts['provider_unknown']}; "
        f"qualified fixes without monotonic time={quality_counts['fix_clock_missing']}"
    )
    print(f"Pairs within {max_delta_ms} ms: {len(paired)}")
    print(
        f"Quality/timing-verified pairs (GPS fix time, age <=2000 ms, accuracy <=30 m): "
        f"{len(verified_pairs)}"
    )
    print(f"CAN speed explicitly unknown: {sum(fields.get('speedKmh') == '--' for _, fields in observations)}")
    print(f"CAN speed field absent: {sum('speedKmh' not in fields for _, fields in observations)}")
    print(f"trip1Km=9999: {sum(fields.get('trip1Km') == '9999' for _, fields in trips)}")
    if any("avgFuelSample" in fields for _, fields in observations):
        print(f"avgFuelSample=0.0: {sum(fields.get('avgFuelSample') == '0.0' for _, fields in observations)}")
    else:
        print("Average fuel: not recorded")
    print(f"instFuelSample=-0.1: {sum(fields.get('instFuelSample') == '-0.1' for _, fields in observations)}")
    print(f"Decoded fuel units (missing metadata = unknown): {dict(collections.Counter(fields.get('fuelUnit', 'unknown') for _, fields in observations))}")
    print("Fuel values are preserved as received from the OEM decoder; units metadata does not validate physical accuracy.")
    if valid_fuel:
        print(f"Nonnegative instFuelSample: {len(valid_fuel)}; range {min(valid_fuel):.1f}..{max(valid_fuel):.1f}")
    if any("gear" in fields for _, fields in trips):
        print(f"Gear counts: {dict(collections.Counter(fields.get('gear', '--') for _, fields in trips))}")
    else:
        print("Gear: not recorded")
    print(f"Pairs with GPS >=30 km/h: {len(moving)}")
    print(f"  instFuelSample=-0.1: {sum(row[1].get('instFuelSample') == '-0.1' for row in moving)}")
    if source_counts["PSA_TRIP"] and not fuel_samples:
        print(f"  decoded gear=P: {sum(row[1].get('gear') == 'P' for row in moving)}")
    print("Counts refer to emitted CAN events; the same GPS event may pair with several CAN events.")
    print("Pairs do not prove fuel units, temporal coverage, or causality.")
    estimates = estimated_consumption(estimate_pairs)
    if not estimates:
        print("Estimated average fuel: unavailable (insufficient covered moving intervals)")
    for (session, source), distance, liters, average in estimates:
        print(f"Estimated average fuel: {average:.2f} L/100km; covered={distance:.6f} km; "
              f"estimatedFuel={liters:.6f} L; session={session} source={source}; "
              "estimated/partial, excludes idle; physical accuracy remains unvalidated")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=pathlib.Path, help="CAN diagnostic log to inspect")
    parser.add_argument("--max-delta-ms", type=int, default=1000)
    args = parser.parse_args()
    if args.max_delta_ms < 0:
        parser.error("--max-delta-ms must be nonnegative")
    if not args.log.is_file():
        parser.error(f"log file not found: {args.log}")
    trips, fuel_samples, gps, gps_rate_summaries = read_events(args.log)
    summarize(trips, fuel_samples, gps, args.max_delta_ms, gps_rate_summaries)


if __name__ == "__main__":
    main()
