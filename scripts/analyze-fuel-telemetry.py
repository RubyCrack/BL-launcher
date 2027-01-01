#!/usr/bin/env python3
"""Analyse CAN or OBD fuel telemetry, or compare both logs from the same recording."""

import argparse
import bisect
import collections
import math
import pathlib
import re


HEADER = r"^(?:\d{2}:\d{2}:\d{2}\.\d{3} )?(?:\+(\d+)ms(?: queueDelayMs=\d+)? )?"
EVENT = re.compile(
    HEADER + r"(PSA_TRIP_SAMPLE|PSA_TRIP|CALLBACK_DASHBOARD|GPS_SAMPLE|GPS_RATE_SUMMARY|"
             r"LOGGER_BACKPRESSURE|LOGGER_QUEUE|FUEL_CONTRACT|SESSION_START|diagnosticSessionId)(?=[ =]|$)(.*)"
)
WALL_TIME = re.compile(r"^(\d{2}):(\d{2}):(\d{2})\.(\d{3}) ")
FIELD = re.compile(r"(?:^|(?<=\s))(\w+)=(\S+)")
LEGACY_DASHBOARD_FIELDS = {
    "odo": "trip1Km",
    "avgFuel": "avgFuelSample",
    "instFuel": "instFuelSample",
    "speed": "speedKmh",
}
INT_MIN_VALUE = str(-(2**31))
# Units and upper bounds of the decoded fields in ObdMode01Pid.
OBD_CHANNELS = {"015E": ("L/h", 65535 / 20), "010D": ("km/h", 255),
                "0110": ("g/s", 65535 / 100), "0150": ("g/s", 2550)}
GPS_GAP_MS = 3000


def nonnegative_int(value):
    if not isinstance(value, str) or not re.fullmatch(r"[0-9]+", value):
        return None
    try:
        return int(value)
    except ValueError:
        return None


def unique_values(items):
    values = {}
    for key, value in items:
        if key not in values:
            values[key] = value
        elif values[key] != value:
            values[key] = None
    return values


def is_nonnegative_finite(value):
    if value is None or isinstance(value, bool):
        return False
    try:
        return math.isfinite(value) and value >= 0
    except (OverflowError, TypeError):
        return False


def maf_factor(air_fuel_ratio, fuel_density):
    afr = number(air_fuel_ratio)
    density = number(fuel_density)
    if afr in (None, 0) or density in (None, 0):
        return None
    denominator = number(afr * density)
    if denominator in (None, 0):
        return None
    factor = number(3600 / denominator)
    return None if factor in (None, 0) else factor


def record_dropped(tag, fields, backpressure, queue_totals, session=0):
    count = nonnegative_int(fields.get("dropped"))
    if count is None:
        return
    if tag == "LOGGER_BACKPRESSURE":
        backpressure[session] += count
    else:
        queue_totals[session] = max(queue_totals[session], count)


def read_events(path):
    trips = []
    fuel_samples = []
    gps = []
    gps_rate_summaries = 0
    backpressure = collections.Counter()
    queue_totals = collections.Counter()
    wall_day_offset_ms = 0
    previous_wall_ms = None
    fuel_contract = {}
    session = 0
    start_ms = 0
    with path.open(encoding="utf-8", errors="replace") as log:
        for line in log:
            event = EVENT.match(line)
            if event is None:
                continue
            event_type = event.group(2)
            if event_type == "SESSION_START":
                session += 1
                start_ms = 0
                fuel_contract = {}
                wall_day_offset_ms = 0
                previous_wall_ms = None
                continue
            if event_type == "diagnosticSessionId":
                start_ms = nonnegative_int(dict(FIELD.findall(line)).get("startedAtElapsedMs")) or 0
                continue
            event_fields = dict(FIELD.findall(event.group(3)))
            if event_type == "FUEL_CONTRACT":
                fuel_contract = event_fields
                continue
            if event_type in ("LOGGER_BACKPRESSURE", "LOGGER_QUEUE"):
                record_dropped(event_type, event_fields, backpressure, queue_totals, session)
                continue
            fields = {**fuel_contract, **event_fields, "_session": session}
            # Prefer the monotonic sample clock. Old logs have a session-relative
            # +Nms prefix; the earliest log has only a wall clock timestamp.
            if "sampleElapsedMs" in fields:
                elapsed_ms = nonnegative_int(fields["sampleElapsedMs"])
                if elapsed_ms is None:
                    continue
            elif event.group(1) is not None:
                elapsed_ms = nonnegative_int(event.group(1))
                if elapsed_ms is None:
                    continue
                elapsed_ms += start_ms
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
    # LOGGER_QUEUE repeats the cumulative session total. Take the larger count per session.
    can_dropped = backpressure | queue_totals
    return trips, sorted(fuel_samples, key=lambda item: item[0]), sorted(gps, key=lambda item: item[0]), gps_rate_summaries, can_dropped


def nearest_sample(samples, times, elapsed_ms, max_delta_ms, eligible=lambda _: True):
    index = bisect.bisect_left(times, elapsed_ms)
    candidates = [samples[i] for i in (index - 1, index) if 0 <= i < len(samples) and eligible(times[i])]
    if not candidates:
        return None
    nearest = min(candidates, key=lambda item: abs(item[0] - elapsed_ms))
    if abs(nearest[0] - elapsed_ms) > max_delta_ms:
        return None
    values = {row[1] for row in samples[bisect.bisect_left(times, nearest[0]):bisect.bisect_right(times, nearest[0])]}
    if None in values or len(values) > 1:
        return None
    return nearest


def estimated_consumption(pairs, gps_index=None):
    """Integrate only covered moving intervals; never bridge missing/invalid samples."""
    def observations():
        for at_ms, fields, fix in pairs:
            key = fields.get("_session", 0), fields.get("_source", "PSA_TRIP_SAMPLE")
            consumption = valid_can_consumption(fields)
            speed = number(fix[1]) if fix is not None else None
            valid = (consumption is not None and speed is not None and 0 < speed <= 300
                     and fix[2].get("_session", 0) == key[0])
            yield (key, at_ms), (consumption, speed, fix[0]) if valid else None

    totals = {}
    previous_by_key = {}
    for (key, at_ms), value in unique_values(observations()).items():
        if value is None:
            previous_by_key.pop(key, None)
            continue
        consumption, speed, fix_ms = value
        previous = previous_by_key.get(key)
        previous_by_key[key] = (at_ms, consumption, speed, fix_ms)
        if previous is None:
            continue
        old_ms, old_consumption, old_speed, old_fix = previous
        if not 0 < at_ms - old_ms <= 5000 or fix_ms <= old_fix:
            continue
        # GPS has its own cadence. Pairing tolerance only controls CAN-to-fix alignment.
        if gps_index is not None and not channel_continuous(
                *gps_index[key[0]], old_fix, fix_ms, old_ms, at_ms, GPS_GAP_MS // 2, lambda v: 0 < v <= 300):
            continue
        hours = (at_ms - old_ms) / 3_600_000
        distance = (old_speed + speed) / 2 * hours
        liters = (old_consumption * old_speed + consumption * speed) / 2 * hours / 100
        covered_km, covered_liters = totals.get(key, (0.0, 0.0))
        totals[key] = (covered_km + distance, covered_liters + liters)
    return [(key, distance, liters, 100 * liters / distance)
            for key, (distance, liters) in totals.items()]


def summarize(trips, fuel_samples, gps, max_delta_ms, gps_rate_summaries=0, loss_by_session=None):
    def reported_count(rows, field):
        return sum(nonnegative_int(fields.get(field)) or 0 for _, fields in rows)

    def session_gaps(rows):
        times = sorted((fields.get("_session", 0), elapsed_ms) for elapsed_ms, fields in rows)
        return [
            later_ms - earlier_ms
            for (earlier_session, earlier_ms), (later_session, later_ms) in zip(times, times[1:])
            if earlier_session == later_session
        ]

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
            fix_ms = nonnegative_int(sample[2].get("fixElapsedMs"))
            if fix_ms is None:
                quality_counts["fix_clock_missing"] += 1
            elif "sampleElapsedMs" in sample[2] and sample[0] - fix_ms != nonnegative_int(sample[2]["fixAgeMs"]):
                quality_counts["fix_clock_invalid"] += 1
            elif sample[1] <= 300:
                verified_fixes.append((fix_ms, sample[1], sample[2]))
    def index_gps_by_session(fixes):
        grouped = collections.defaultdict(list)
        for sample in sorted(fixes, key=lambda row: row[0]):
            grouped[sample[2].get("_session", 0)].append(sample)
        return {key: (rows, [row[0] for row in rows]) for key, rows in grouped.items()}

    gps = usable_gps
    gps_by_session = index_gps_by_session(gps)
    verified_by_session = index_gps_by_session(verified_fixes)
    sessions_with_samples = {fields.get("_session", 0) for _, fields in fuel_samples}
    trip_fallback = [row for row in trips if "instFuelSample" in row[1]
                     and row[1].get("_session", 0) not in sessions_with_samples]
    observations = sorted(fuel_samples + trip_fallback, key=lambda row: row[0])
    paired = []
    verified_count = 0
    estimate_pairs = []
    for elapsed_ms, fields in observations:
        session = fields.get("_session", 0)
        samples, times = gps_by_session.get(session, ((), ()))
        sample = nearest_sample(samples, times, elapsed_ms, max_delta_ms)
        if sample is not None:
            paired.append((elapsed_ms, fields, sample))
        fixes, fix_times = verified_by_session.get(session, ((), ()))
        verified = nearest_sample(fixes, fix_times, elapsed_ms, max_delta_ms)
        estimate_pairs.append((elapsed_ms, fields, verified))
        if verified is not None:
            verified_count += 1

    valid_fuel = [v for _, fields in observations if (v := decoded_fuel(fields.get("instFuelSample"))) is not None]

    moving = [row for row in paired if row[2][1] > 30.0]
    suppressed = reported_count(trips, "suppressed")
    reports_suppressed = any("suppressed" in fields for _, fields in trips)
    source_counts = collections.Counter(fields.get("_source", "PSA_TRIP") for _, fields in trips)
    print(f"Logged PSA_TRIP events: {source_counts['PSA_TRIP']}")
    print(f"Logged PSA_TRIP_SAMPLE events: {len(fuel_samples)}")
    if fuel_samples:
        sample_gaps = session_gaps(fuel_samples)
        print(f"Sample gate skipped CAN callbacks: {reported_count(fuel_samples, 'callbacksSuppressed')}")
        print(f"Fuel sample gaps >3000 ms: {sum(gap > 3000 for gap in sample_gaps)}; max: {max(sample_gaps, default=0)} ms")
    if source_counts["CALLBACK_DASHBOARD"]:
        print(f"Logged CALLBACK_DASHBOARD events: {source_counts['CALLBACK_DASHBOARD']}")
    print(f"Reported suppressed CAN callbacks: {suppressed if reports_suppressed else 'not logged'}")
    print(f"Fuel observations used for pairing: {len(fuel_samples)} PSA_TRIP_SAMPLE, "
          f"{len(trip_fallback)} trip state fallback")
    print(
        f"GPS_SAMPLE with speed: {gps_total}; retained for exploratory pairing: {len(gps)}; "
        f"quality/timing-verified GPS: {len(verified_fixes)}"
    )
    gps_gaps = session_gaps((elapsed_ms, fields) for elapsed_ms, _, fields in gps)
    print(f"GPS gaps >{GPS_GAP_MS} ms: {sum(gap > GPS_GAP_MS for gap in gps_gaps)}; max: {max(gps_gaps, default=0)} ms")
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
        f"qualified fixes without monotonic time={quality_counts['fix_clock_missing']}; "
        f"inconsistent fix clocks={quality_counts['fix_clock_invalid']}"
    )
    print(f"Pairs within {max_delta_ms} ms: {len(paired)}")
    print(
        f"Quality/timing-verified pairs (GPS fix time, age <=2000 ms, accuracy <=30 m): "
        f"{verified_count}"
    )
    print(f"CAN speed explicitly unknown: {sum(fields.get('speedKmh') == '--' for _, fields in observations)}")
    print(f"CAN speed field absent: {sum('speedKmh' not in fields for _, fields in observations)}")
    print(f"trip1Km=9999: {sum(fields.get('trip1Km') == '9999' for _, fields in trips)}")
    sampled_averages = [fields for _, fields in fuel_samples if "avgFuelSample" in fields]
    sessions_with_sampled_averages = {fields.get("_session", 0) for fields in sampled_averages}
    oem_averages = [decoded_fuel(fields["avgFuelSample"]) for fields in sampled_averages]
    oem_averages.extend(
        decoded_fuel(fields["avgFuelSample"]) for _, fields in trips
        if "avgFuelSample" in fields and fields.get("_session", 0) not in sessions_with_sampled_averages
    )
    if oem_averages:
        positive_averages = [value for value in oem_averages if value is not None and value > 0]
        print(f"OEM average fuel (unvalidated): samples={len(oem_averages)} "
              f"zero={oem_averages.count(0.0)} invalid={oem_averages.count(None)}")
        if positive_averages:
            print(f"Positive OEM average fuel: {len(positive_averages)}; "
                  f"range {min(positive_averages):g}..{max(positive_averages):g}")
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
    print(f"Pairs with GPS >30 km/h: {len(moving)}")
    print(f"  instFuelSample=-0.1: {sum(row[1].get('instFuelSample') == '-0.1' for row in moving)}")
    if source_counts["PSA_TRIP"] and not fuel_samples:
        print(f"  decoded gear=P: {sum(row[1].get('gear') == 'P' for row in moving)}")
    print("Counts refer to emitted CAN events; the same GPS event may pair with several CAN events.")
    print("Pairs do not prove fuel units, temporal coverage, or causality.")
    loss_by_session = loss_by_session or {}
    if loss_by_session:
        sessions = ", ".join(str(session) for session in sorted(loss_by_session))
        print(f"CAN logger backpressure: dropped={sum(loss_by_session.values())} lines")
        print(f"Estimated average fuel: unavailable (CAN logger loss has no sample timestamps; sessions={sessions})")
    estimates = estimated_consumption(
        (pair for pair in estimate_pairs if pair[1].get("_session", 0) not in loss_by_session),
        verified_by_session)
    if not estimates and not loss_by_session:
        if not observations:
            reason = "no CAN fuel samples"
        elif not any(fields.get("fuelUnit") == "L/100km" for _, fields in observations):
            reason = "no confirmed L/100km unit"
        elif not any(valid_can_consumption(fields) is not None for _, fields in observations):
            reason = "no valid CAN consumption readings"
        elif not verified_count:
            reason = "no verified GPS pairs"
        else:
            reason = "insufficient covered moving intervals"
        print(f"Estimated average fuel: unavailable ({reason})")
    for (session, source), distance, liters, average in sorted(estimates):
        print(f"Estimated average fuel: {average:.2f} L/100km; covered={distance:.6f} km; "
              f"estimatedFuel={liters:.6f} L; session={session} source={source}; "
              "estimated/partial, excludes idle; physical accuracy remains unvalidated")


def recording_identity(path):
    identity = None
    started = False
    with path.open(encoding="utf-8", errors="replace") as log:
        for line in log:
            if "SESSION_START" not in line and "diagnosticSessionId=" not in line:
                continue
            event = EVENT.match(line)
            if event is None:
                continue
            if event.group(2) == "SESSION_START":
                if started or identity is not None:
                    return None
                started = True
            if event.group(2) == "diagnosticSessionId":
                if line.count("diagnosticSessionId=") != 1 or line.count("startedAtElapsedMs=") != 1:
                    return None
                fields = dict(FIELD.findall(line))
                session = fields.get("diagnosticSessionId", "")
                start = fields.get("startedAtElapsedMs")
                if not re.fullmatch(r"[A-Za-z0-9_-]{1,80}", session) or nonnegative_int(start) is None:
                    return None
                if identity is not None:
                    return None
                identity = session, start
    return identity


def number(value):
    if isinstance(value, bool):
        return None
    try:
        result = float(value)
        return result if math.isfinite(result) and result >= 0 else None
    except (ValueError, TypeError, OverflowError):
        return None


def decoded_fuel(raw):
    value = number(raw)
    return value if value is not None and value <= 6553.4 else None


def valid_can_consumption(fields):
    return decoded_fuel(fields.get("instFuelSample")) if fields.get("fuelUnit") == "L/100km" else None


def read_obd(path):
    channels = collections.defaultdict(list)
    display = []
    comparisons = []
    latencies = collections.defaultdict(list)
    backpressure = collections.Counter()
    queue_totals = collections.Counter()
    with path.open(encoding="utf-8", errors="replace") as log:
        for raw_line in log:
            tag, _, _ = raw_line.strip().partition(" ")
            if tag in ("LOGGER_BACKPRESSURE", "LOGGER_QUEUE"):
                record_dropped(tag, dict(FIELD.findall(raw_line)), backpressure, queue_totals)
                continue
            if tag not in ("OBD_PID", "FUEL_AVERAGE_DISPLAY", "OBD_STATE", "OBD_POWER", "OBD_GAP",
                           "OBD_CONNECTION", "FUEL_COMPARISON_AVERAGE", "OBD_SCALE_LIMIT_SKIPPED"):
                continue
            fields = dict(FIELD.findall(raw_line))
            time = nonnegative_int(fields.get("sampleElapsedMs"))
            if tag == "OBD_SCALE_LIMIT_SKIPPED":
                if fields.get("pid") == "0150":
                    channels["0150"].append((time or 0, None))
                continue
            if time is None:
                continue
            if tag == "OBD_STATE":
                if fields.get("stage") != "LIVE":
                    channels["discontinuity"].append((time, None))
                continue
            if tag in ("OBD_POWER", "OBD_CONNECTION", "OBD_GAP"):
                channels["discontinuity"].append((time, None))
                continue
            if tag == "FUEL_COMPARISON_AVERAGE":
                comparisons.append((time, fields))
                continue
            if tag == "FUEL_AVERAGE_DISPLAY":
                display.append((time, fields))
                continue
            pid = fields.get("pid", "?")
            latency = number(fields.get("latencyMs"))
            if latency is not None:
                latencies[pid].append(latency)
            value = number(fields.get("value")) if fields.get("status") == "ok" else None
            if pid in OBD_CHANNELS:
                unit, maximum = OBD_CHANNELS[pid]
                valid = value is not None and value <= maximum and fields.get("unit") == unit
                channels[pid].append((time, value if valid else None))
    total_dropped = max(backpressure[0], queue_totals[0])
    if total_dropped:
        channels["backpressure_dropped"] = [(0, total_dropped)]
    for channel in channels.values():
        channel.sort(key=lambda row: row[0])
    display.sort(key=lambda row: row[0])
    comparisons.sort(key=lambda row: row[0])
    return channels, display, latencies, comparisons


def logger_loss_reason(can_dropped, channels):
    sources = []
    if can_dropped:
        sources.append("CAN")
    if channels.get("backpressure_dropped"):
        sources.append("OBD")
    if sources:
        return f"{' and '.join(sources)} logger loss has no sample timestamps"
    return None


def uninterrupted_between(interruptions, first, last):
    lower, upper = sorted((first, last))
    after_lower = bisect.bisect_left(interruptions, lower)
    return after_lower == len(interruptions) or interruptions[after_lower] > upper


def bracket_bounds(times, at, max_delta_ms, interruptions):
    index = bisect.bisect_left(times, at)
    if index == 0 or index == len(times) or times[index] == at:
        return None
    left_time, right_time = times[index - 1], times[index]
    if right_time - left_time > 2 * max_delta_ms or not uninterrupted_between(interruptions, left_time, right_time):
        return None
    return left_time, right_time


def boundary_pair(samples, times, at, max_delta_ms, interruptions):
    bounds = bracket_bounds(times, at, max_delta_ms, interruptions)
    if bounds is None:
        return None
    left_time, right_time = bounds
    left_values = {row[1] for row in samples[bisect.bisect_left(times, left_time):bisect.bisect_right(times, left_time)]}
    right_values = {row[1] for row in samples[bisect.bisect_left(times, right_time):bisect.bisect_right(times, right_time)]}
    if (None in left_values or len(left_values) != 1 or None in right_values or len(right_values) != 1):
        return None
    left_value, right_value = next(iter(left_values)), next(iter(right_values))
    if not is_nonnegative_finite(left_value) or not is_nonnegative_finite(right_value):
        return None
    return (left_time, left_value), (right_time, right_value)


def interval_points(samples, times, start, end, first_value, last_value, max_delta_ms, interruptions):
    def boundary_value(at, fallback):
        pair = boundary_pair(samples, times, at, max_delta_ms, interruptions)
        if pair is None:
            return fallback
        (left_t, left_v), (right_t, right_v) = pair
        return left_v + (right_v - left_v) * (at - left_t) / (right_t - left_t)

    deduped = []
    for row in samples[bisect.bisect_right(times, start):bisect.bisect_left(times, end)]:
        if not deduped or deduped[-1][0] != row[0]:
            deduped.append(row)
    return [(start, boundary_value(start, first_value)), *deduped, (end, boundary_value(end, last_value))]


def integrate_hourly(points):
    return sum((right - left) * (first + last) / 7_200_000
               for (left, first), (right, last) in zip(points, points[1:]))


def channel_continuous(channel, times, first, last, start, end, max_delta_ms, valid):
    # Both endpoints were matched. Internal samples must cover the whole interval without gaps or conflicts.
    lower = min(start, first, last)
    upper = max(end, first, last)
    previous_time = previous_value = None
    for index in range(bisect.bisect_left(times, lower), bisect.bisect_right(times, upper)):
        time, value = channel[index][:2]
        if not valid(value):
            return False
        if previous_time is not None:
            if time == previous_time and value != previous_value:
                return False
            if max(start, previous_time + max_delta_ms) < min(end, time - max_delta_ms):
                return False
        previous_time, previous_value = time, value
    return True


def compare_obd(can_samples, channels, max_delta_ms, can_dropped=0, *, minimum_speed=30, include_idle=False):
    """Align CAN and OBD on the same speed and integrate only paired intervals."""
    fuel = sorted(channels.get("015E", []), key=lambda row: row[0])
    speed = sorted(channels.get("010D", []), key=lambda row: row[0])
    fuel_times = [time for time, _ in fuel]
    speed_times = [time for time, _ in speed]
    interruptions = sorted(time for time, _ in channels.get("discontinuity", []))
    # Backpressure counts have no sample timestamps, so no interval can be certified.
    can_integrate = not logger_loss_reason(can_dropped, channels)

    def moving(value):
        if not is_nonnegative_finite(value):
            return False
        return value >= 0 if include_idle else value > minimum_speed

    def boundary_participates_with_zero(at):
        bounds = bracket_bounds(speed_times, at, max_delta_ms, interruptions)
        if bounds is None:
            return False
        return any(
            row[1] == 0
            for t in bounds
            for row in speed[bisect.bisect_left(speed_times, t):bisect.bisect_right(speed_times, t)]
        )

    can_by_time = unique_values(((fields.get("_session", 0), now), valid_can_consumption(fields)) for now, fields in can_samples)
    seen_can = set()
    distance = can_liters = obd_liters = 0.0
    can_complete = True
    previous = None
    pairs = []
    coverage = []
    for now, fields in sorted(can_samples, key=lambda item: (item[1].get("_session", 0), item[0])):
        session = fields.get("_session", 0)
        if (session, now) in seen_can:
            continue
        seen_can.add((session, now))
        can = can_by_time[(session, now)]
        def eligible(sample_at):
            return uninterrupted_between(interruptions, now, sample_at)
        fuel_row = nearest_sample(fuel, fuel_times, now, max_delta_ms, eligible)
        speed_row = nearest_sample(speed, speed_times, now, max_delta_ms, eligible)
        if (can is None or fuel_row is None or not is_nonnegative_finite(fuel_row[1]) or speed_row is None
                or not moving(speed_row[1])):
            previous = None
            continue
        speed_kmh = speed_row[1]
        obd_rate = fuel_row[1]
        if speed_kmh > 0:
            pairs.append((now, can, 100 * obd_rate / speed_kmh, max(abs(now - fuel_row[0]), abs(now - speed_row[0]))))
        earlier = previous
        previous = (now, session, speed_kmh, can, obd_rate, fuel_row[0], speed_row[0])
        if can_integrate and earlier is not None:
            old, old_session, old_speed, old_can, old_obd, old_fuel_at, old_speed_at = earlier
            if (old_session == session and 0 < now - old <= 5000 and uninterrupted_between(interruptions, old, now)
                    and channel_continuous(fuel, fuel_times, old_fuel_at, fuel_row[0], old, now, max_delta_ms, is_nonnegative_finite)
                    and channel_continuous(speed, speed_times, old_speed_at, speed_row[0], old, now, max_delta_ms, moving)):
                zero_boundary = boundary_participates_with_zero(old) or boundary_participates_with_zero(now)
                if not include_idle and zero_boundary:
                    continue
                speeds = interval_points(speed, speed_times, old, now, old_speed, speed_kmh,
                                         max_delta_ms, interruptions)
                if not all(moving(value) for _, value in speeds):
                    continue
                distance += integrate_hourly(speeds)
                if old_speed == 0 or speed_kmh == 0 or zero_boundary or any(value == 0 for _, value in speeds):
                    can_complete = False
                else:
                    # Never interpolate L/100km across speed == 0 (physically undefined and blows up on clamped values).
                    for (left, left_speed), (right, right_speed) in zip(speeds, speeds[1:]):
                        left_can = old_can + (can - old_can) * (left - old) / (now - old)
                        right_can = old_can + (can - old_can) * (right - old) / (now - old)
                        hours = (right - left) / 3_600_000
                        can_liters += hours * (
                            left_can * (2 * left_speed + right_speed) + right_can * (left_speed + 2 * right_speed)
                        ) / (6 * 100)
                obd_liters += integrate_hourly(interval_points(
                    fuel, fuel_times, old, now, old_obd, obd_rate, max_delta_ms, interruptions))
                coverage.append((old, now))
    return pairs, distance, (can_liters if can_complete else None), obd_liters, coverage


def obd_average(channels, max_delta_ms):
    """Integrate covered OBD intervals, including fuel used while stationary."""
    if channels.get("backpressure_dropped"):
        return 0.0, 0.0, 0
    speed = sorted(channels.get("010D", []), key=lambda row: row[0])
    speed_by_time = unique_values(speed)
    fuel = sorted(channels.get("015E", []), key=lambda row: row[0])
    fuel_times = [time for time, _ in fuel]
    interruptions = sorted(time for time, _ in channels.get("discontinuity", []))
    distance = liters = 0.0
    covered_ms = 0
    for (start, first_speed), (end, last_speed) in zip(speed, speed[1:]):
        if (not is_nonnegative_finite(speed_by_time[start]) or not is_nonnegative_finite(speed_by_time[end])
                or not 0 < end - start <= min(5000, 2 * max_delta_ms)):
            continue
        if not uninterrupted_between(interruptions, start, end):
            continue
        first = nearest_sample(fuel, fuel_times, start, max_delta_ms,
                               lambda at: uninterrupted_between(interruptions, start, at))
        last = nearest_sample(fuel, fuel_times, end, max_delta_ms,
                              lambda at: uninterrupted_between(interruptions, end, at))
        if first is None or last is None or not is_nonnegative_finite(first[1]) or not is_nonnegative_finite(last[1]):
            continue
        if not channel_continuous(fuel, fuel_times, first[0], last[0], start, end, max_delta_ms, is_nonnegative_finite):
            continue
        hours = (end - start) / 3_600_000
        distance += (first_speed + last_speed) * hours / 2
        liters += integrate_hourly(interval_points(
            fuel, fuel_times, start, end, first[1], last[1], max_delta_ms, interruptions))
        covered_ms += end - start
    return distance, liters, covered_ms


def compare_launcher_interval(can_samples, channels, display, max_delta_ms, can_dropped=0):
    """Use accumulator deltas so stored consumption before the capture is excluded."""
    if reason := logger_loss_reason(can_dropped, channels):
        print(f"Capture window averages: unavailable ({reason})")
        return
    if len(display) < 2:
        print("Capture window averages: unavailable (fewer than 2 display samples)")
        return
    if (any(not is_nonnegative_finite(time) for time, _ in display)
            or any(not is_nonnegative_finite(time) for time, _ in can_samples)):
        print("Capture window averages: unavailable (non-finite timestamp)")
        return
    first_ms, first = display[0]
    last_ms, _ = display[-1]
    epoch = first.get("epoch")
    if (epoch in (None, "", "--")
            or any(later_ms <= earlier_ms for (earlier_ms, _), (later_ms, _) in zip(display, display[1:]))
            or any(row.get("epoch") != epoch for _, row in display)):
        print("Capture window averages: unavailable (missing epoch, epoch changed, or non-increasing timestamps)")
        return
    parsed_totals = [(number(row.get("distanceKm")), number(row.get("fuelLiters"))) for _, row in display]
    if any(km is None or fl is None for km, fl in parsed_totals):
        print("Capture window averages: unavailable (missing distance/fuel totals)")
        return
    first_km, first_liters = parsed_totals[0]
    last_km, last_liters = parsed_totals[-1]
    if last_liters < first_liters:
        print("Capture window averages: unavailable (negative fuel delta)")
        return
    if any(
        later_km < earlier_km or later_fl < earlier_fl
        for (earlier_km, earlier_fl), (later_km, later_fl) in zip(parsed_totals, parsed_totals[1:])
    ):
        print("Capture window averages: unavailable (non-monotonic distance/fuel totals)")
        return
    distance = last_km - first_km
    liters = last_liters - first_liters
    if distance <= 0:
        print("Capture window averages: unavailable (no positive distance delta)")
        return
    samples = [(time, row) for time, row in can_samples if first_ms <= time <= last_ms]
    if (not samples or len({row.get("_session", 0) for _, row in samples}) != 1
            or any(valid_can_consumption(row) is None for _, row in samples)):
        print("Capture window averages: unavailable (incomplete CAN/OBD coverage in window)")
        return
    unique_times = len({time for time, _ in samples})
    _, overlap, can_liters, obd_liters, coverage = compare_obd(samples, channels, max_delta_ms, minimum_speed=0, include_idle=True)
    if not coverage or len(coverage) != unique_times - 1 or overlap <= 0:
        print("Capture window averages: unavailable (incomplete CAN/OBD coverage in window)")
        return
    interruptions = [time for time, _ in channels.get("discontinuity", [])]
    start_offset = coverage[0][0] - first_ms
    end_offset = last_ms - coverage[-1][1]
    if max(start_offset, end_offset) > max_delta_ms:
        print("Capture window averages: unavailable (endpoint offset exceeds max delta)")
        return
    if (not uninterrupted_between(interruptions, first_ms, coverage[0][0])
            or not uninterrupted_between(interruptions, coverage[-1][1], last_ms)):
        print("Capture window averages: unavailable (OBD discontinuity at window boundary)")
        return
    can_label = "unavailable (includes idle)" if can_liters is None else f"{100 * can_liters / overlap:.2f}"
    print(f"Capture window averages: launcher delta={100 * liters / distance:.2f}, CAN={can_label}, "
          f"OBD={100 * obd_liters / overlap:.2f} L/100km; launcher distance={distance:.3f} km; "
          f"CAN/OBD distance={overlap:.3f} km; endpoint offsets={start_offset}/{end_offset} ms")


def fuel_rate_from_maf(channels, air_fuel_ratio, fuel_density):
    """Return (fuel_rate_samples, basis) in L/h without mutating channels."""
    direct = channels.get("015E", [])
    if any(value is not None for _, value in direct):
        return direct, "direct PID 015E"
    maf = channels.get("0110", [])
    if air_fuel_ratio is not None and fuel_density is not None and any(value is not None for _, value in maf):
        factor = maf_factor(air_fuel_ratio, fuel_density)
        if factor is None:
            return direct, None
        estimated = [
            (time, number(parsed * factor) if (parsed := number(value)) is not None else None)
            for time, value in maf
        ]
        return estimated, (f"MAF estimate (standard PID 0110 scale; "
                           f"air/fuel ratio={air_fuel_ratio:g}; fuel density={fuel_density:g} g/L)")
    return direct, None


def summarize_matched(can_samples, channels, max_delta_ms, can_dropped):
    pairs, distance, can_liters, obd_liters, coverage = compare_obd(can_samples, channels, max_delta_ms, can_dropped)
    if pairs:
        mean_difference = sum(abs(can - obd) for _, can, obd, _ in pairs) / len(pairs)
        signed_difference = sum(obd - can for _, can, obd, _ in pairs) / len(pairs)
        print(f"CAN vs OBD instant: {len(pairs)} pairs, mean absolute difference={mean_difference:.2f} L/100km")
        print(f"  Mean signed difference (OBD minus CAN)={signed_difference:+.2f} L/100km; speed >30 km/h")
        print(f"  Maximum pairing offset={max(offset for _, _, _, offset in pairs)} ms")
    else:
        print("CAN vs OBD instant: unavailable (requires fresh OBD speed >30 km/h and fuel rate, and CAN in L/100km)")
    if reason := logger_loss_reason(can_dropped, channels):
        print(f"CAN vs OBD averages: unavailable ({reason})")
    elif distance:
        can_label = "unavailable" if can_liters is None else f"{100 * can_liters / distance:.2f}"
        print(f"Matched moving averages: CAN={can_label}, OBD={100 * obd_liters / distance:.2f} L/100km; "
              f"covered={distance:.3f} km from t={coverage[0][0]} to t={coverage[-1][1]} ms, "
              "speed >30 km/h; excludes gaps and idle")
    else:
        print("CAN vs OBD averages: unavailable (insufficient overlapping moving intervals)")


def summarize_obd(can_samples, path, max_delta_ms, air_fuel_ratio=None, fuel_density=None, *, can_dropped=0):
    channels, display, latencies, comparisons = read_obd(path)
    fuel_series, basis = fuel_rate_from_maf(channels, air_fuel_ratio, fuel_density)
    effective_channels = {**channels, "015E": fuel_series}
    if basis is not None:
        print(f"OBD fuel source: {basis}")
        if basis.startswith("MAF estimate"):
            raw_limits = channels.get("0150", [])
            maf_limits = [value for _, value in raw_limits if value is not None and value > 0]
            if maf_limits:
                print(f"WARNING: PID 0150 reported positive MAF scale limit ({max(maf_limits):g} g/s); "
                      "standard PID 0110 scale was used (sameEcu=unverified).")
            elif any(value is None for _, value in raw_limits) or not any(value == 0 for _, value in raw_limits):
                print("WARNING: PID 0150 MAF scale limit is missing, failed, or skipped; "
                      "standard PID 0110 scale is unverified.")
    obd_dropped = sum(count for _, count in channels.get("backpressure_dropped", []))
    if obd_dropped:
        print(f"OBD logger backpressure: dropped={obd_dropped} lines")
    for pid, values in sorted(latencies.items()):
        ordered = sorted(values)
        print(f"OBD {pid}: {len(values)} exchanges, p50 latency={ordered[(len(values) - 1) // 2]:.0f} ms, max={ordered[-1]:.0f} ms")
    if can_samples is not None:
        summarize_matched(can_samples, effective_channels, max_delta_ms, can_dropped)
    obd_distance, obd_liters, obd_ms = obd_average(effective_channels, max_delta_ms)
    if obd_distance:
        print(f"OBD-only average: {100 * obd_liters / obd_distance:.2f} L/100km; "
              f"covered={obd_distance:.3f} km, {obd_ms / 1000:.1f} s, fuel={obd_liters:.6f} L; "
              "includes covered idle, excludes gaps; coverage may differ from CAN")
    else:
        if obd_dropped:
            reason = "OBD logger loss"
        elif not any(value is not None for _, value in fuel_series):
            reason = "no usable fuel rate from PID 015E or calibrated MAF"
        elif not any(value is not None for _, value in channels.get("010D", [])):
            reason = "no usable speed from PID 010D"
        else:
            reason = "insufficient covered distance"
        print(f"OBD-only average: unavailable ({reason})")
    if display:
        _, latest = display[-1]
        print(f"Launcher average: {latest.get('average', '--')} L/100km; "
              f"historical={latest.get('historical', '--')}, accumulated distance={latest.get('distanceKm', '--')} km")
        print("The launcher average may include distance accumulated before this recording.")
        if can_samples is not None:
            compare_launcher_interval(can_samples, effective_channels, display, max_delta_ms, can_dropped)
    else:
        print("Launcher average: no display sample in this recording")
    if comparisons:
        _, latest = comparisons[-1]
        print(f"Session-only CAN estimate: {latest.get('average', '--')} L/100km; "
              f"covered distance={latest.get('distanceKm', '--')} km")
    if not any(value is not None for _, value in fuel_series) and any(value is not None for _, value in channels.get("0110", [])):
        print("MAF was captured. A fuel estimate from MAF needs a validated air/fuel ratio and fuel density.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", nargs="?", type=pathlib.Path, help="CAN diagnostic log to inspect")
    parser.add_argument("--obd-log", type=pathlib.Path, help="OBD log, alone or with CAN from the same recording")
    parser.add_argument("--max-delta-ms", type=int, default=1000,
                        help="maximum pairing offset in ms. GPS estimates need distinct moving fixes with "
                             f"gaps up to {GPS_GAP_MS} ms. OBD interpolation can use brackets up to twice this gap. "
                             "0 permits exact pairs only and disables OBD integration")
    parser.add_argument("--maf-air-fuel-ratio", type=float, help="mass ratio calibrated for the standard PID 0110 scale")
    parser.add_argument("--fuel-density-g-l", type=float, help="calibrated fuel density in g/L for a MAF estimate")
    args = parser.parse_args()
    if args.max_delta_ms < 0:
        parser.error("--max-delta-ms must be nonnegative")
    calibration = (args.maf_air_fuel_ratio, args.fuel_density_g_l)
    if any(value is not None for value in calibration):
        if args.obd_log is None or any(number(value) in (None, 0) for value in calibration):
            parser.error("MAF estimation requires an OBD log, positive --maf-air-fuel-ratio and positive --fuel-density-g-l")
        if maf_factor(*calibration) is None:
            parser.error("MAF calibration product is outside the representable range")
    if args.log is None and args.obd_log is None:
        parser.error("provide a CAN log or --obd-log")
    if args.log is not None and not args.log.is_file():
        parser.error(f"log file not found: {args.log}")
    if args.obd_log is not None:
        if not args.obd_log.is_file():
            parser.error(f"OBD log file not found: {args.obd_log}")
        identity = recording_identity(args.obd_log)
        if args.log is None:
            if identity is None:
                parser.error("expected a single OBD recording with a valid session ID and monotonic start")
            summarize_obd(None, args.obd_log, args.max_delta_ms, *calibration)
            return
        if identity is None or identity != recording_identity(args.log):
            parser.error("CAN and OBD logs must contain the same recording ID and monotonic start")
    trips, fuel_samples, gps, gps_rate_summaries, loss_by_session = read_events(args.log)
    summarize(trips, fuel_samples, gps, args.max_delta_ms, gps_rate_summaries, loss_by_session)
    if args.obd_log is not None:
        summarize_obd(fuel_samples, args.obd_log, args.max_delta_ms, *calibration,
                      can_dropped=sum(loss_by_session.values()))


if __name__ == "__main__":
    main()
