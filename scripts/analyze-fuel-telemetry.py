#!/usr/bin/env python3
"""Analyse CAN fuel telemetry and optionally compare an OBD recording of the same session."""

import argparse
import bisect
import collections
import math
import pathlib
import re


EVENT = re.compile(
    r"(?:\+(\d+)ms(?: queueDelayMs=\d+)? )?"
    r"(PSA_TRIP_SAMPLE|PSA_TRIP|CALLBACK_DASHBOARD|GPS_SAMPLE|GPS_RATE_SUMMARY|LOGGER_BACKPRESSURE|LOGGER_QUEUE) (.*)"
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
        event_type = event.group(2)
        event_fields = dict(FIELD.findall(event.group(3)))
        if event_type in ("LOGGER_BACKPRESSURE", "LOGGER_QUEUE"):
            dropped = event_fields.get("dropped", "")
            if re.fullmatch(r"[0-9]+", dropped):
                count = int(dropped)
                if event_type == "LOGGER_BACKPRESSURE":
                    backpressure[session] += count
                else:
                    queue_totals[session] = max(queue_totals[session], count)
            continue
        fields = {**fuel_contract, **event_fields, "_session": session}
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
    # LOGGER_QUEUE repeats the cumulative session total. Take the larger count per session.
    can_dropped = backpressure | queue_totals
    return trips, sorted(fuel_samples, key=lambda item: item[0]), sorted(gps, key=lambda item: item[0]), gps_rate_summaries, can_dropped


def nearest_sample(samples, times, elapsed_ms, max_delta_ms, eligible=lambda _: True):
    index = bisect.bisect_left(times, elapsed_ms)
    candidates = [samples[i] for i in (index - 1, index) if 0 <= i < len(samples) and eligible(times[i])]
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
        consumption = valid_can_consumption(fields)
        try:
            speed = float(fix[1]) if fix is not None else float("nan")
        except (ValueError, TypeError):
            speed = float("nan")
        valid = (consumption is not None and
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


def summarize(trips, fuel_samples, gps, max_delta_ms, gps_rate_summaries=0, loss_by_session=None):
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
    verified_pairs = []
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
    print(f"Fuel observations used for pairing: {len(fuel_samples)} PSA_TRIP_SAMPLE, "
          f"{len(trip_fallback)} trip state fallback")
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
    loss_by_session = loss_by_session or {}
    if loss_by_session:
        sessions = ", ".join(str(session) for session in sorted(loss_by_session))
        print(f"CAN logger backpressure: dropped={sum(loss_by_session.values())} lines")
        print(f"Estimated average fuel: unavailable (CAN logger loss has no sample timestamps; sessions={sessions})")
    estimates = estimated_consumption(sorted(
        (pair for pair in estimate_pairs if pair[1].get("_session", 0) not in loss_by_session),
        key=lambda pair: pair[1].get("_session", 0),
    ))
    if not estimates and not loss_by_session:
        print("Estimated average fuel: unavailable (insufficient covered moving intervals)")
    for (session, source), distance, liters, average in estimates:
        print(f"Estimated average fuel: {average:.2f} L/100km; covered={distance:.6f} km; "
              f"estimatedFuel={liters:.6f} L; session={session} source={source}; "
              "estimated/partial, excludes idle; physical accuracy remains unvalidated")


def recording_identity(path):
    identity = set()
    with path.open(encoding="utf-8", errors="replace") as log:
        for line in log:
            if "diagnosticSessionId=" in line:
                fields = dict(FIELD.findall(line))
                if "startedAtElapsedMs" in fields:
                    identity.add((fields["diagnosticSessionId"], fields["startedAtElapsedMs"]))
    return next(iter(identity)) if len(identity) == 1 else None


def number(value):
    try:
        result = float(value)
        return result if math.isfinite(result) and result >= 0 else None
    except (ValueError, TypeError):
        return None


def valid_can_consumption(fields):
    if fields.get("fuelUnit") != "L/100km":
        return None
    value = number(fields.get("instFuelSample"))
    return value if value is not None and value <= 6553.4 else None


def read_obd(path):
    channels = collections.defaultdict(list)
    display = []
    comparisons = []
    latencies = collections.defaultdict(list)
    backpressure_dropped = 0
    with path.open(encoding="utf-8", errors="replace") as log:
        for raw_line in log:
            tag, _, _ = raw_line.strip().partition(" ")
            if tag == "LOGGER_BACKPRESSURE":
                fields = dict(FIELD.findall(raw_line))
                backpressure_dropped += int(number(fields.get("dropped")) or 0)
                continue
            if tag not in ("OBD_PID", "FUEL_AVERAGE_DISPLAY", "OBD_STATE", "OBD_POWER", "OBD_CONNECTION", "FUEL_COMPARISON_AVERAGE"):
                continue
            fields = dict(FIELD.findall(raw_line))
            try:
                time = int(fields["sampleElapsedMs"])
            except (KeyError, ValueError):
                continue
            if tag == "OBD_STATE":
                if fields.get("stage") != "LIVE":
                    channels["discontinuity"].append((time, None))
                continue
            if tag in ("OBD_POWER", "OBD_CONNECTION"):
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
            expected_unit = {"015E": "L/h", "010D": "km/h", "0110": "g/s"}.get(pid)
            if expected_unit is not None:
                channels[pid].append((time, value if fields.get("unit") == expected_unit else None))
    if backpressure_dropped:
        channels["backpressure_dropped"] = [(0, backpressure_dropped)]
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


def compare_obd(can_samples, channels, max_delta_ms, can_dropped=0):
    """Align CAN and OBD on the same speed and integrate only paired moving intervals."""
    fuel, speed = channels.get("015E", []), channels.get("010D", [])
    fuel_times = [time for time, _ in fuel]
    speed_times = [time for time, _ in speed]
    interruptions = [time for time, _ in channels.get("discontinuity", [])]
    # Backpressure counts have no sample timestamps, so no interval can be certified.
    can_integrate = not logger_loss_reason(can_dropped, channels)

    def uninterrupted_between(first, last):
        lower, upper = sorted((first, last))
        after_lower = bisect.bisect_left(interruptions, lower)
        return after_lower == len(interruptions) or interruptions[after_lower] > upper

    def continuous(channel, times, first, last, start, end, valid):
        # Both endpoints were matched. Internal samples must cover the whole interval as well.
        lower, upper = sorted((first, last))
        window = channel[bisect.bisect_left(times, lower):bisect.bisect_right(times, upper)]
        if not all(valid(value) for _, value in window):
            return False
        for (left, _), (right, _) in zip(window, window[1:]):
            if max(start, left + max_delta_ms) < min(end, right - max_delta_ms):
                return False
        return True

    distance = can_liters = obd_liters = 0.0
    previous = None
    pairs = []
    coverage = []
    for now, fields in sorted(can_samples, key=lambda item: item[0]):
        can = valid_can_consumption(fields)
        def eligible(sample_at):
            return uninterrupted_between(now, sample_at)
        fuel_row = nearest_sample(fuel, fuel_times, now, max_delta_ms, eligible)
        speed_row = nearest_sample(speed, speed_times, now, max_delta_ms, eligible)
        if can is None or fuel_row is None or speed_row is None or fuel_row[1] is None or not speed_row[1]:
            previous = None
            continue
        speed_kmh = speed_row[1]
        obd_rate = fuel_row[1]
        pairs.append((now, can, 100 * obd_rate / speed_kmh, max(abs(now - fuel_row[0]), abs(now - speed_row[0]))))
        if can_integrate and previous is not None:
            old, old_speed, old_can, old_obd, old_fuel_at, old_speed_at = previous
            if (0 < now - old <= 5000 and uninterrupted_between(old, now)
                    and continuous(fuel, fuel_times, old_fuel_at, fuel_row[0], old, now, lambda v: v is not None)
                    and continuous(speed, speed_times, old_speed_at, speed_row[0], old, now, bool)):
                hours = (now - old) / 3_600_000
                distance += (old_speed + speed_kmh) * hours / 2
                can_liters += (old_can * old_speed + can * speed_kmh) * hours / 200
                obd_liters += (old_obd + obd_rate) * hours / 2
                coverage.append((old, now))
        previous = (now, speed_kmh, can, obd_rate, fuel_row[0], speed_row[0])
    return pairs, distance, can_liters, obd_liters, coverage


def compare_launcher_interval(can_samples, channels, display, max_delta_ms, can_dropped=0):
    """Use accumulator deltas so stored consumption before the capture is excluded."""
    if reason := logger_loss_reason(can_dropped, channels):
        print(f"Capture window averages: unavailable ({reason})")
        return
    if len(display) < 2:
        print("Capture window averages: unavailable (fewer than 2 display samples)")
        return
    first_ms, first = display[0]
    last_ms, last = display[-1]
    if first.get("epoch") != last.get("epoch") or first_ms >= last_ms:
        print("Capture window averages: unavailable (epoch changed or non-increasing timestamps)")
        return
    totals = [number(row.get(field)) for row in (first, last) for field in ("distanceKm", "fuelLiters")]
    if any(total is None for total in totals):
        print("Capture window averages: unavailable (missing distance/fuel totals)")
        return
    first_km, first_liters, last_km, last_liters = totals
    distance = last_km - first_km
    liters = last_liters - first_liters
    if distance <= 0 or liters < 0:
        print("Capture window averages: unavailable (no positive distance delta)")
        return
    samples = [(time, row) for time, row in can_samples if first_ms <= time <= last_ms]
    pairs, overlap, can_liters, obd_liters, coverage = compare_obd(samples, channels, max_delta_ms)
    if not coverage or len(coverage) != len(samples) - 1 or len(pairs) != len(samples):
        print("Capture window averages: unavailable (incomplete CAN/OBD coverage in window)")
        return
    start_offset = coverage[0][0] - first_ms
    end_offset = last_ms - coverage[-1][1]
    if max(start_offset, end_offset) > max_delta_ms:
        print("Capture window averages: unavailable (endpoint offset exceeds max delta)")
        return
    print(f"Capture window averages: launcher delta={100 * liters / distance:.2f}, CAN={100 * can_liters / overlap:.2f}, "
          f"OBD={100 * obd_liters / overlap:.2f} L/100km; launcher distance={distance:.3f} km; "
          f"CAN/OBD distance={overlap:.3f} km; endpoint offsets={start_offset}/{end_offset} ms")


def fuel_rate_from_maf(channels, air_fuel_ratio, fuel_density):
    """Return (fuel_rate_samples, basis) in L/h without mutating channels."""
    direct = channels.get("015E", [])
    if any(value is not None for _, value in direct):
        return direct, "direct PID 015E"
    maf = channels.get("0110", [])
    if air_fuel_ratio is not None and fuel_density is not None and any(value is not None for _, value in maf):
        estimated = [(time, value * 3600 / (air_fuel_ratio * fuel_density) if value is not None else None)
                     for time, value in maf]
        return estimated, f"MAF estimate (air/fuel ratio={air_fuel_ratio:g}; fuel density={fuel_density:g} g/L)"
    return direct, None


def summarize_obd(can_samples, path, max_delta_ms, air_fuel_ratio=None, fuel_density=None, *, can_dropped=0):
    channels, display, latencies, comparisons = read_obd(path)
    fuel_series, basis = fuel_rate_from_maf(channels, air_fuel_ratio, fuel_density)
    effective_channels = {**channels, "015E": fuel_series}
    if basis is not None:
        print(f"OBD fuel source: {basis}")
    obd_dropped = sum(count for _, count in channels.get("backpressure_dropped", []))
    if obd_dropped:
        print(f"OBD logger backpressure: dropped={obd_dropped} lines")
    for pid, values in sorted(latencies.items()):
        ordered = sorted(values)
        print(f"OBD {pid}: {len(values)} exchanges, p50 latency={ordered[(len(values) - 1) // 2]:.0f} ms, max={ordered[-1]:.0f} ms")
    pairs, distance, can_liters, obd_liters, coverage = compare_obd(can_samples, effective_channels, max_delta_ms, can_dropped)
    if pairs:
        mean_difference = sum(abs(can - obd) for _, can, obd, _ in pairs) / len(pairs)
        print(f"CAN vs OBD instant: {len(pairs)} pairs, mean absolute difference={mean_difference:.2f} L/100km")
        print(f"  Maximum pairing offset={max(offset for _, _, _, offset in pairs)} ms")
    else:
        print("CAN vs OBD instant: unavailable (requires fresh OBD speed and fuel rate, and CAN in L/100km)")
    if reason := logger_loss_reason(can_dropped, channels):
        print(f"CAN vs OBD averages: unavailable ({reason})")
    elif distance:
        print(f"Matched moving averages: CAN={100 * can_liters / distance:.2f}, OBD={100 * obd_liters / distance:.2f} L/100km; "
              f"covered={distance:.3f} km from t={coverage[0][0]} to t={coverage[-1][1]} ms, excluding gaps and idle")
    else:
        print("CAN vs OBD averages: unavailable (insufficient overlapping moving intervals)")
    if display:
        _, latest = display[-1]
        print(f"Launcher average: {latest.get('average', '--')} L/100km; "
              f"historical={latest.get('historical', '--')}, accumulated distance={latest.get('distanceKm', '--')} km")
        print("The launcher average may include distance accumulated before this recording.")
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
    parser.add_argument("log", type=pathlib.Path, help="CAN diagnostic log to inspect")
    parser.add_argument("--obd-log", type=pathlib.Path, help="OBD diagnostic log from the same recording")
    parser.add_argument("--max-delta-ms", type=int, default=1000)
    parser.add_argument("--maf-air-fuel-ratio", type=float, help="calibrated mass ratio for a MAF estimate")
    parser.add_argument("--fuel-density-g-l", type=float, help="calibrated fuel density in g/L for a MAF estimate")
    args = parser.parse_args()
    if args.max_delta_ms < 0:
        parser.error("--max-delta-ms must be nonnegative")
    calibration = (args.maf_air_fuel_ratio, args.fuel_density_g_l)
    if any(value is not None for value in calibration):
        if args.obd_log is None or any(number(value) in (None, 0) for value in calibration):
            parser.error("MAF estimation requires an OBD log, positive --maf-air-fuel-ratio and positive --fuel-density-g-l")
        if number(math.prod(calibration)) in (None, 0):
            parser.error("MAF calibration product is outside the representable range")
    if not args.log.is_file():
        parser.error(f"log file not found: {args.log}")
    if args.obd_log is not None:
        if not args.obd_log.is_file():
            parser.error(f"OBD log file not found: {args.obd_log}")
        identity = recording_identity(args.log)
        if identity is None or identity != recording_identity(args.obd_log):
            parser.error("CAN and OBD logs must contain the same recording ID and monotonic start")
    trips, fuel_samples, gps, gps_rate_summaries, loss_by_session = read_events(args.log)
    summarize(trips, fuel_samples, gps, args.max_delta_ms, gps_rate_summaries, loss_by_session)
    if args.obd_log is not None:
        summarize_obd(fuel_samples, args.obd_log, args.max_delta_ms, *calibration,
                      can_dropped=sum(loss_by_session.values()))


if __name__ == "__main__":
    main()
