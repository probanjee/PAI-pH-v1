# PAI calling prototype

This prototype prepares a single outbound AI call. The Android button shares a JSON request. The desktop launcher submits it to a hosted voice assistant after confirmation. No call is made by the Android button.

## Provider setup

1. Create a Vapi account and a published assistant named PAI.
2. Set its first message to identify it as an AI, for example “Hello, I’m PAI, an AI assistant. Is now a good time to talk?”
3. Set its system prompt to use `{{callGoal}}` as the call purpose. Have it stop if the recipient declines and avoid requesting sensitive information.
4. Import a phone number that supports outbound calls and note its Vapi phone number ID.
5. Set the environment variables `VAPI_API_KEY`, `VAPI_ASSISTANT_ID`, and `VAPI_PHONE_NUMBER_ID` on the desktop running the launcher.

Provider setup and usage may incur costs. A free inbound-only number does not support outbound calls. See the [Vapi phone quickstart](https://docs.vapi.ai/quickstart/phone).

## Try a request

On Android, tap **Prepare AI call**, enter the recipient’s international number and purpose, then share the JSON text to your desktop. Save it as `request.json`.

From this folder, preview the request with

```powershell
python paicall.py --request request.json
```

To request a real call after confirming the recipient agrees, run

```powershell
python paicall.py --request request.json --place-call
```

You can also pass `--number` and `--goal` directly. A live request may incur charges. This prototype does not provide an in-app call connection or takeover.

Run offline tests with `python -B -m unittest`.
