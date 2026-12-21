"""Prepare or place one consented PAI call through Vapi. No calls by default."""
import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.request


def make_payload(number, goal, assistant_id, phone_number_id):
    if not re.fullmatch(r"\+[1-9]\d{7,14}", number):
        raise ValueError("Use an international number such as +15555550100.")
    if not goal.strip() or len(goal) > 500:
        raise ValueError("Enter a call purpose of 1–500 characters.")
    if not assistant_id or not phone_number_id:
        raise ValueError("Set VAPI_ASSISTANT_ID and VAPI_PHONE_NUMBER_ID.")
    return {
        "assistantId": assistant_id,
        "phoneNumberId": phone_number_id,
        "customer": {"number": number},
        "assistantOverrides": {"variableValues": {"callGoal": goal.strip()}},
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--request", help="JSON file containing number and goal")
    parser.add_argument("--number", help="Destination in international format")
    parser.add_argument("--goal", help="Purpose to give the assistant")
    parser.add_argument("--place-call", action="store_true", help="Request a live call after confirmation")
    args = parser.parse_args()
    data = {}
    try:
        if args.request:
            with open(args.request, encoding="utf-8-sig") as f:
                data = json.load(f)
            if not isinstance(data, dict):
                raise ValueError("Request must be a JSON object.")
        number = args.number or data.get("number", "")
        goal = args.goal or data.get("goal", "")
        payload = make_payload(number, goal, os.getenv("VAPI_ASSISTANT_ID", ""),
                               os.getenv("VAPI_PHONE_NUMBER_ID", ""))
        if not args.place_call:
            print(json.dumps(payload, indent=2))
            print("Preview only. No call placed.")
            return 0
        key = os.getenv("VAPI_API_KEY", "")
        if not key:
            raise ValueError("Set VAPI_API_KEY before placing a call.")
        print(f"One potentially billable call to {number}")
        print(f"Purpose: {goal}")
        if input(f"Confirm the recipient agrees to an AI call. Type {number} to continue: ").strip() != number:
            print("Cancelled.")
            return 1
        request = urllib.request.Request(
            "https://api.vapi.ai/call",
            data=json.dumps(payload).encode("utf-8"),
            headers={"Authorization": "Bearer " + key, "Content-Type": "application/json"},
            method="POST",
        )
        with urllib.request.urlopen(request, timeout=30) as response:
            result = json.load(response)
        print("Call requested. ID:", result.get("id", "unavailable"))
        return 0
    except (ValueError, OSError, urllib.error.URLError) as exc:
        print("Call launcher:", exc, file=sys.stderr)
        if isinstance(exc, (TimeoutError, urllib.error.URLError)):
            print("If the request timed out, check the provider dashboard before retrying.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
