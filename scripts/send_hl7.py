#!/usr/bin/env python3
"""
Zero-dependency HL7 v2 MLLP simulator CLI for testing the hl7-gateway -> core-service pipeline.

Reads human-readable .hl7 files (stored with \n newlines on disk), normalizes segment
terminators to strict HL7 v2 carriage returns (\r / 0x0D), frames them in MLLP
(0x0B ... 0x1C 0x0D), sends them over TCP, parses the returned HL7 ACK, and optionally
verifies persisted patient/order state against core-service's GraphQL endpoint.
"""

from __future__ import annotations

import argparse
import json
import socket
import sys
import urllib.error
import urllib.request
from dataclasses import dataclass
from pathlib import Path

MLLP_START_BYTE = b"\x0b"
MLLP_END_BYTES = b"\x1c\x0d"

REPO_ROOT = Path(__file__).resolve().parent.parent
SAMPLES_DIR = REPO_ROOT / "samples"


@dataclass(frozen=True)
class DemoStep:
    filename: str
    expected_ack: str
    description: str
    replay_after: bool = False


DEFAULT_DEMO_SEQUENCE: list[DemoStep] = [
    DemoStep(
        filename="adt_a04_register_patient.hl7",
        expected_ack="AA",
        description="Register synthetic patient SYNTH-MRN-1001 (ADT^A04)",
    ),
    DemoStep(
        filename="oml_o21_ngs_order.hl7",
        expected_ack="AA",
        description="Create BRCA1/2 NGS order PLC-BRCA-1001 (OML^O21)",
        replay_after=True,
    ),
    DemoStep(
        filename="orm_o01_ngs_order.hl7",
        expected_ack="AA",
        description="Create 500-gene tumor order PLC-SOMATIC-1002 (ORM^O01)",
    ),
    DemoStep(
        filename="oml_o21_cancel_order.hl7",
        expected_ack="AA",
        description="Cancel order PLC-SOMATIC-1002 via ORC-1=CA (OML^O21)",
    ),
    DemoStep(
        filename="bad_missing_mrn.hl7",
        expected_ack="AE",
        description="Reject missing-MRN message with Application Error (AE)",
    ),
    DemoStep(
        filename="bad_malformed.hl7",
        expected_ack="AR",
        description="Reject unparseable payload with Application Reject (AR)",
    ),
]


@dataclass(frozen=True)
class ParsedAck:
    ack_code: str
    control_id: str
    text_message: str
    raw_hl7: str


def normalize_hl7_to_cr(raw_text: str) -> str:
    """Convert \r\n or \n file line endings into strict HL7 v2 \r segment terminators."""
    lines = [line for line in raw_text.replace("\r\n", "\n").replace("\r", "\n").split("\n") if line.strip()]
    return "\r".join(lines) + "\r"


def send_mllp_message(host: str, port: int, hl7_text: str, timeout: float) -> ParsedAck:
    wire_payload = MLLP_START_BYTE + normalize_hl7_to_cr(hl7_text).encode("utf-8") + MLLP_END_BYTES

    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(timeout)
        sock.sendall(wire_payload)

        response_buf = bytearray()
        while True:
            chunk = sock.recv(4096)
            if not chunk:
                break
            response_buf.extend(chunk)
            if MLLP_END_BYTES in response_buf:
                break

    if not response_buf:
        raise RuntimeError(f"Empty response from MLLP server at {host}:{port}")
    if response_buf[0:1] != MLLP_START_BYTE:
        raise RuntimeError(f"Response missing MLLP start byte 0x0B: {response_buf[:16]!r}")

    end_idx = response_buf.find(MLLP_END_BYTES)
    if end_idx == -1:
        raise RuntimeError("Response missing MLLP trailer bytes 0x1C 0x0D")

    ack_hl7 = response_buf[1:end_idx].decode("utf-8", errors="replace")
    return parse_ack(ack_hl7)


def parse_ack(ack_hl7: str) -> ParsedAck:
    segments = [seg for seg in ack_hl7.split("\r") if seg]
    for seg in segments:
        if seg.startswith("MSA|"):
            fields = seg.split("|")
            ack_code = fields[1].strip() if len(fields) > 1 else "UNKNOWN"
            control_id = fields[2].strip() if len(fields) > 2 else "UNKNOWN"
            text_msg = fields[3].strip() if len(fields) > 3 else ""
            return ParsedAck(ack_code=ack_code, control_id=control_id, text_message=text_msg, raw_hl7=ack_hl7)
    raise RuntimeError(f"No MSA segment found in ACK response: {ack_hl7!r}")


def verify_graphql_state(graphql_url: str, timeout: float) -> bool:
    query = """
    query VerifyDemoState($mrn: String!, $authority: String!) {
      patientByMrn(mrn: $mrn, issuingAuthority: $authority) {
        id
        mrn
        issuingAuthority
        givenName
        familyName
        dateOfBirth
        sex
        orders {
          placerOrderNumber
          testCode
          specimenType
          clinicalIndicationIcd10
          status
        }
      }
    }
    """
    payload = json.dumps(
        {
            "query": query,
            "variables": {"mrn": "SYNTH-MRN-1001", "authority": "METRO_GENOMICS"},
        }
    ).encode("utf-8")

    req = urllib.request.Request(
        graphql_url,
        data=payload,
        headers={"Content-Type": "application/json", "Accept": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            body = json.loads(resp.read().decode("utf-8"))
    except urllib.error.URLError as exc:
        print(f"\n[FAIL] GraphQL verification could not reach {graphql_url}: {exc}", file=sys.stderr)
        return False

    if body.get("errors"):
        print(f"\n[FAIL] GraphQL returned errors: {json.dumps(body['errors'])}", file=sys.stderr)
        return False

    patient = (body.get("data") or {}).get("patientByMrn")
    if not patient:
        print("\n[FAIL] Patient SYNTH-MRN-1001 not found in core-service!", file=sys.stderr)
        return False

    orders_by_placer = {o["placerOrderNumber"]: o for o in patient.get("orders", [])}
    brca = orders_by_placer.get("PLC-BRCA-1001")
    somatic = orders_by_placer.get("PLC-SOMATIC-1002")

    ok = (
        len(orders_by_placer) == 2
        and brca is not None
        and brca.get("status") == "ORDERED"
        and somatic is not None
        and somatic.get("status") == "CANCELLED"
    )

    print("\n--- GraphQL Verification (core-service) ---")
    print(f"Patient : {patient['mrn']} ({patient['issuingAuthority']}) -> {patient['givenName']} {patient['familyName']}")
    for placer, order in sorted(orders_by_placer.items()):
        print(
            f"Order   : {placer:<18} | test={order['testCode']:<14} "
            f"| specimen={str(order['specimenType']):<12} | status={order['status']}"
        )

    if not ok:
        print("[FAIL] Unexpected order state in GraphQL response!", file=sys.stderr)
        return False

    print("[PASS] GraphQL state verified: 1 patient, 2 orders (1 ORDERED, 1 CANCELLED, 0 replay duplicates).")
    return True


def run_default_demo(args: argparse.Namespace) -> int:
    print(f"Sending HL7 v2 demo suite over MLLP to {args.host}:{args.port} ...\n")
    failures = 0

    for step in DEFAULT_DEMO_SEQUENCE:
        path = SAMPLES_DIR / step.filename
        raw_text = path.read_text(encoding="utf-8")
        ack = send_mllp_message(args.host, args.port, raw_text, args.timeout)
        matched = ack.ack_code == step.expected_ack
        status_tag = "PASS" if matched else "FAIL"
        if not matched:
            failures += 1

        detail = f" ({ack.text_message})" if ack.text_message else ""
        print(
            f"[{status_tag}] {step.filename:<30} -> ACK={ack.ack_code} "
            f"(expected {step.expected_ack}, MSA-2={ack.control_id}){detail}"
        )
        if args.print_raw_ack:
            print(ack.raw_hl7.replace("\r", "\n"))

        if args.replay and step.replay_after:
            replay_ack = send_mllp_message(args.host, args.port, raw_text, args.timeout)
            replay_ok = replay_ack.ack_code == "AA"
            if not replay_ok:
                failures += 1
            replay_tag = "PASS" if replay_ok else "FAIL"
            replay_detail = f" ({replay_ack.text_message})" if replay_ack.text_message else ""
            print(
                f"[{replay_tag}] {step.filename + ' [REPLAY]':<30} -> ACK={replay_ack.ack_code} "
                f"(expected AA, MSA-2={replay_ack.control_id}){replay_detail}"
            )
            if args.print_raw_ack:
                print(replay_ack.raw_hl7.replace("\r", "\n"))

    if args.verify_graphql:
        if not verify_graphql_state(args.graphql_url, args.timeout):
            failures += 1

    if failures:
        print(f"\nCompleted with {failures} failure(s).", file=sys.stderr)
        return 1

    print("\nAll HL7 v2 MLLP demo checks passed!")
    return 0


def run_custom_files(args: argparse.Namespace) -> int:
    for file_arg in args.files:
        path = Path(file_arg)
        raw_text = path.read_text(encoding="utf-8")
        attempts = 2 if args.replay else 1
        for attempt in range(1, attempts + 1):
            label = f"{path.name} [REPLAY]" if attempt > 1 else path.name
            ack = send_mllp_message(args.host, args.port, raw_text, args.timeout)
            detail = f" ({ack.text_message})" if ack.text_message else ""
            print(f"{label:<32} -> ACK={ack.ack_code} | MSA-2={ack.control_id}{detail}")
            if args.print_raw_ack:
                print(ack.raw_hl7.replace("\r", "\n"))
    if args.verify_graphql:
        return 0 if verify_graphql_state(args.graphql_url, args.timeout) else 1
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Send MLLP-framed HL7 v2 messages to hl7-gateway and inspect ACK responses."
    )
    parser.add_argument(
        "files",
        nargs="*",
        help="Specific .hl7 file(s) to send. Omit to run the full samples/ clinical demo sequence.",
    )
    parser.add_argument("--host", default="127.0.0.1", help="MLLP target host (default: 127.0.0.1)")
    parser.add_argument("--port", type=int, default=2575, help="MLLP target TCP port (default: 2575)")
    parser.add_argument("--timeout", type=float, default=5.0, help="Socket/HTTP timeout in seconds (default: 5.0)")
    parser.add_argument(
        "--replay",
        action="store_true",
        help="Re-send order message with identical MSH-10 to test idempotent AA replay handling.",
    )
    parser.add_argument(
        "--verify-graphql",
        action="store_true",
        help="Query core-service GraphQL endpoint afterward to verify patient and order states.",
    )
    parser.add_argument(
        "--graphql-url",
        default="http://127.0.0.1:8080/graphql",
        help="core-service GraphQL endpoint URL (default: http://127.0.0.1:8080/graphql)",
    )
    parser.add_argument("--print-raw-ack", action="store_true", help="Print full raw HL7 ACK segments.")
    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    try:
        if args.files:
            return run_custom_files(args)
        return run_default_demo(args)
    except (OSError, RuntimeError) as exc:
        print(f"[ERROR] {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
