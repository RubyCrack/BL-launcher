#!/usr/bin/env python3
"""Inspect a passive candump -L recording from the C4 B7 CAN-INFO network."""

import argparse
import pathlib
import re
import sys


DISPLAY_ID = "1A1"
TRIP_BY_ID = {"2A1": 1, "261": 2}
SUPPORTED_IDS = (DISPLAY_ID, *TRIP_BY_ID)
FRAME = re.compile(
    r"\((\d+\.\d+)\)\s+(\S+)\s+"
    rf"({'|'.join(SUPPORTED_IDS)})#"
    r"((?:[0-9a-f]{2}){0,8})(?:\s+([RT]))?",
    re.I,
)
DISPLAY_ACTIONS = {0x80: "show", 0x7F: "hide", 0xFF: "clear"}
DISPLAY_MESSAGES = {
    0x0F: "particle filter blockage risk",
    0x7E: "engine management fault",
    0x7F: "emissions system fault",
    0x81: "low particle filter additive",
}


def decode_line(line, skipped_lengths=None):
    match = FRAME.fullmatch(line.strip())
    if match is None:
        return None
    timestamp, interface, frame_id, payload, direction = match.groups()
    frame_id = frame_id.upper()
    data = bytes.fromhex(payload)
    if frame_id == DISPLAY_ID and len(data) == 8:
        action = DISPLAY_ACTIONS.get(data[0], f"unknown_0x{data[0]:02X}")
        details = f"display={action} messageCode=0x{data[1]:02X}"
        if action == "show" and data[1] in DISPLAY_MESSAGES:
            details += f" message={DISPLAY_MESSAGES[data[1]]}"
    elif frame_id in TRIP_BY_ID and len(data) == 5:
        trip = TRIP_BY_ID[frame_id]
        # shortcut: FF is ambiguous in the reference; confirm against the OEM display before decoding it.
        average = "--" if data[3] == 0xFF else f"{data[3] / 10:.1f}"
        details = f"trip={trip} avgFuelCandidateLPer100Km={average}"
    else:
        if skipped_lengths is not None:
            key = (frame_id, len(data))
            skipped_lengths[key] = skipped_lengths.get(key, 0) + 1
        return None
    marker = f" direction={direction.upper()}" if direction else ""
    return f"{timestamp} {interface} 0x{frame_id} data={payload.upper()} {details}{marker}"


def main():
    parser = argparse.ArgumentParser(
        description=__doc__,
        epilog=(
            f"Display labels for 0x{DISPLAY_ID} are adapted from the PSA CAN-INFO message table "
            "(https://autowp.github.io/). Trip averages are candidate readings in L/100 km. "
            "'--' means the candidate fuel byte is 0xFF, which this reader leaves uninterpreted "
            "until its meaning is confirmed on the vehicle."
        ),
    )
    parser.add_argument("capture", type=pathlib.Path)
    args = parser.parse_args()
    matched = False
    skipped_lengths = {}
    try:
        with args.capture.open(encoding="utf-8", errors="replace") as capture:
            for line in capture:
                decoded = decode_line(line, skipped_lengths)
                if decoded is not None:
                    print(decoded)
                    matched = True
    except OSError as error:
        parser.error(str(error))
    if not matched:
        ids = ", ".join(f"0x{frame_id}" for frame_id in SUPPORTED_IDS)
        extra = ""
        if skipped_lengths:
            seen = ", ".join(f"0x{fid}({length}B)x{count}" for (fid, length), count in sorted(skipped_lengths.items()))
            extra = f" Saw unsupported payload lengths: {seen}."
        sys.exit(f"No matching CAN-INFO frames. Searched for IDs {ids} in candump -L format.{extra}")


if __name__ == "__main__":
    main()
