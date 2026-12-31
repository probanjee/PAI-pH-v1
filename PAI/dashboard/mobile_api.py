"""
dashboard/mobile_api.py — Compact OS mobile bridge endpoints mounted onto
PAI's existing FastAPI DashboardServer (reuses exact Bearer token auth).

Every endpoint calls PAI's real Python modules (weather_report, web_search,
flight_finder, send_message, system_monitor, background_monitor,
computer_settings, holo_3d_viewer, artifact_registry, gemini) with zero mock
data and explicit confirmation flags for sensitive actions (messages, power,
outbound AI calls).

Can also run standalone for testing/pairing without the full live-voice UI:
    python -m dashboard.mobile_api
"""

from __future__ import annotations

import asyncio
import json
import os
import platform
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Callable

try:
    from fastapi import FastAPI, Request
    from fastapi.responses import FileResponse, JSONResponse
except ImportError:
    FastAPI = Any  # type: ignore
    Request = Any  # type: ignore
    FileResponse = Any  # type: ignore
    JSONResponse = Any  # type: ignore

BASE_DIR = Path(__file__).resolve().parent.parent
if str(BASE_DIR) not in sys.path:
    sys.path.insert(0, str(BASE_DIR))

_REMINDERS_PATH = BASE_DIR / "memory" / "mobile_reminders.json"
_POWER_CONFIRM_ACTIONS = {"standby", "sleep_display", "lock", "restart", "shutdown"}
_MEDIA_KEYS = {
    "play_pause": "playpause",
    "next": "nexttrack",
    "prev": "prevtrack",
    "vol_up": "volumeup",
    "vol_down": "volumedown",
    "mute": "volumemute",
}


def _load_reminders() -> list[dict[str, Any]]:
    try:
        if _REMINDERS_PATH.is_file():
            data = json.loads(_REMINDERS_PATH.read_text(encoding="utf-8"))
            if isinstance(data, list):
                return data
    except Exception:
        pass
    return []


def _save_reminders(items: list[dict[str, Any]]) -> None:
    _REMINDERS_PATH.parent.mkdir(parents=True, exist_ok=True)
    _REMINDERS_PATH.write_text(json.dumps(items[:100], indent=2, ensure_ascii=False), encoding="utf-8")


def _check_vapi_ready() -> bool:
    return bool(
        os.getenv("VAPI_API_KEY", "").strip()
        and os.getenv("VAPI_ASSISTANT_ID", "").strip()
        and os.getenv("VAPI_PHONE_NUMBER_ID", "").strip()
    )


def _weather_alerts(data: dict[str, Any]) -> list[str]:
    alerts: list[str] = []
    cur = data.get("current") or {}
    daily = data.get("daily") or {}
    code = cur.get("weather_code")
    try:
        c = int(code)
    except (TypeError, ValueError):
        c = -1
    if c in (95, 96, 99):
        alerts.append("Thunderstorm / hail alert — seek shelter.")
    elif c in (65, 67, 82):
        alerts.append("Heavy rain / flash-flood risk.")
    elif c in (75, 86):
        alerts.append("Heavy snow advisory.")
    wind = cur.get("wind_speed_10m")
    if isinstance(wind, (int, float)) and wind >= 50:
        alerts.append(f"High wind warning ({wind} km/h).")
    temp = cur.get("temperature_2m")
    if isinstance(temp, (int, float)) and temp >= 40:
        alerts.append(f"Extreme heat alert ({temp}°C).")
    elif isinstance(temp, (int, float)) and temp <= 0:
        alerts.append(f"Freeze alert ({temp}°C).")
    d_codes = daily.get("weather_code") or []
    if any(isinstance(x, (int, float)) and int(x) in (95, 96, 99) for x in d_codes[:2]):
        alerts.append("Storm expected in next 48 hours.")
    return alerts


def _allowed_images() -> list[dict[str, Any]]:
    from core import artifact_registry

    seen: set[str] = set()
    out: list[dict[str, Any]] = []
    exts = {".png", ".jpg", ".jpeg", ".webp", ".bmp"}

    for item in artifact_registry.list_recent_artifacts(limit=30, existing_only=True):
        p = Path(str(item.get("path", "")))
        if p.is_file() and p.suffix.lower() in exts:
            rp = str(p.resolve())
            if rp.lower() not in seen:
                seen.add(rp.lower())
                out.append({
                    "name": p.name,
                    "label": item.get("label") or p.stem,
                    "kind": item.get("kind") or "image",
                    "created_at": item.get("created_at") or "",
                    "size": p.stat().st_size,
                    "path": rp,
                })

    holo_dir = artifact_registry.HOLO_IMAGES_DIR
    if holo_dir.is_dir():
        for p in sorted(holo_dir.iterdir(), key=lambda f: f.stat().st_mtime, reverse=True):
            if p.is_file() and p.suffix.lower() in exts:
                rp = str(p.resolve())
                if rp.lower() not in seen:
                    seen.add(rp.lower())
                    out.append({
                        "name": p.name,
                        "label": p.stem.replace("_", " ")[:60],
                        "kind": "holo_image",
                        "created_at": time.strftime("%Y-%m-%dT%H:%M:%S", time.localtime(p.stat().st_mtime)),
                        "size": p.stat().st_size,
                        "path": rp,
                    })
            if len(out) >= 30:
                break
    return out


def _execute_power(action: str) -> tuple[bool, str]:
    from actions import computer_settings as cs

    if action == "lock":
        cs.lock_screen()
        return True, "Desktop locked."
    if action == "sleep_display":
        cs.sleep_display()
        return True, "Desktop display put to sleep."
    if action == "standby":
        if platform.system() == "Windows":
            subprocess.Popen(["rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0"])
            return True, "Desktop entering standby."
        if platform.system() == "Darwin":
            subprocess.Popen(["pmset", "sleepnow"])
            return True, "Desktop entering sleep."
        subprocess.Popen(["systemctl", "suspend"])
        return True, "Desktop suspending."
    if action == "restart":
        cs.restart_computer()
        return True, "Desktop restart initiated."
    if action == "shutdown":
        cs.shutdown_computer()
        return True, "Desktop shutdown initiated."
    return False, f"Unknown power action: {action}"


def _execute_media(action: str) -> tuple[bool, str]:
    key = _MEDIA_KEYS.get(action)
    if not key:
        return False, f"Unknown media action: {action}"
    import pyautogui

    pyautogui.press(key)
    return True, f"Sent media command: {action}"


def _fetch_leetcode(query: str) -> dict[str, Any]:
    """Fetch real problem metadata from public LeetCode GraphQL + optional Gemini DP hint."""
    q = (query or "").strip()
    if not q or q.lower() in ("daily", "today", "potd"):
        gql = {
            "query": (
                "query { activeDailyCodingChallengeQuestion { date link "
                "question { questionFrontendId title titleSlug difficulty acRate topicTags { name } } } }"
            )
        }
    else:
        gql = {
            "query": (
                "query($search: String!) { problemsetQuestionList: questionList("
                "categorySlug: \"\" limit: 5 skip: 0 filters: { searchKeywords: $search }) { "
                "questions: data { questionFrontendId title titleSlug difficulty acRate topicTags { name } } } }"
            ),
            "variables": {"search": q},
        }
    req = urllib.request.Request(
        "https://leetcode.com/graphql",
        data=json.dumps(gql).encode("utf-8"),
        headers={"Content-Type": "application/json", "User-Agent": "PAI-Compact-OS/1.0"},
        method="POST",
    )
    problems: list[dict[str, Any]] = []
    with urllib.request.urlopen(req, timeout=12) as resp:
        payload = json.loads(resp.read().decode("utf-8"))
    data = payload.get("data") or {}
    if "activeDailyCodingChallengeQuestion" in data:
        daily = data["activeDailyCodingChallengeQuestion"]
        qn = daily.get("question") or {}
        problems.append({
            "id": qn.get("questionFrontendId", ""),
            "title": qn.get("title", ""),
            "slug": qn.get("titleSlug", ""),
            "difficulty": qn.get("difficulty", ""),
            "ac_rate": round(float(qn.get("acRate") or 0), 1),
            "tags": [t.get("name", "") for t in (qn.get("topicTags") or [])],
            "url": f"https://leetcode.com{daily.get('link', '')}",
            "date": daily.get("date", ""),
        })
    else:
        qs = (data.get("problemsetQuestionList") or {}).get("questions") or []
        for qn in qs:
            slug = qn.get("titleSlug", "")
            problems.append({
                "id": qn.get("questionFrontendId", ""),
                "title": qn.get("title", ""),
                "slug": slug,
                "difficulty": qn.get("difficulty", ""),
                "ac_rate": round(float(qn.get("acRate") or 0), 1),
                "tags": [t.get("name", "") for t in (qn.get("topicTags") or [])],
                "url": f"https://leetcode.com/problems/{slug}/",
            })

    hint = ""
    if problems:
        try:
            from core import gemini

            top = problems[0]
            hint = gemini.text(
                f"Give a concise mobile-friendly hint & DP/algorithm state recurrence for LeetCode "
                f"{top['id']}. {top['title']} ({top['difficulty']}). Max 6 short lines, no filler.",
                tier=gemini.FAST,
            ).strip()
        except Exception:
            hint = ""
    return {"ok": True, "problems": problems, "hint": hint}


def _latest_android_apk() -> dict[str, Any] | None:
    """Return real metadata for the compiled PAI Compact OS APK on disk."""
    import hashlib

    apk = BASE_DIR.parent / "PAI-Android" / "build" / "PAI-HoloOS-dev.apk"
    if not apk.is_file():
        return None
    meta_path = apk.parent / "holo-os-meta.json"
    meta: dict[str, Any] = {}
    if meta_path.is_file():
        try:
            raw = json.loads(meta_path.read_text(encoding="utf-8-sig"))
            if isinstance(raw, dict):
                meta = raw
        except Exception:
            meta = {}
    data = apk.read_bytes()
    sha = hashlib.sha256(data).hexdigest()
    st = apk.stat()
    v_code = int(meta.get("version_code") or 0)
    v_name = str(meta.get("version_name") or "").strip()
    if not v_code or not v_name:
        ps1 = BASE_DIR.parent / "PAI-Android" / "holo-os" / "build-holo.ps1"
        if ps1.is_file():
            txt = ps1.read_text(encoding="utf-8", errors="ignore")
            mc = re.search(r'"--version-code",\s*"(\d+)"', txt)
            mn = re.search(r'"--version-name",\s*"([^"]+)"', txt)
            if mc:
                v_code = int(mc.group(1))
            if mn:
                v_name = mn.group(1)
    return {
        "path": str(apk.resolve()),
        "filename": apk.name,
        "version_code": v_code,
        "version_name": v_name or "0.0.0",
        "size": st.st_size,
        "sha256": sha,
        "built_at": time.strftime("%Y-%m-%d %H:%M", time.localtime(st.st_mtime)),
    }


def _place_vapi_call(number: str, goal: str) -> tuple[bool, dict[str, Any]]:
    if not re.fullmatch(r"\+[1-9]\d{7,14}", number):
        return False, {"error": "Use international format, e.g. +15555550100."}
    goal = goal.strip()
    if not goal or len(goal) > 500:
        return False, {"error": "Call purpose must be 1–500 characters."}
    api_key = os.getenv("VAPI_API_KEY", "").strip()
    assistant_id = os.getenv("VAPI_ASSISTANT_ID", "").strip()
    phone_id = os.getenv("VAPI_PHONE_NUMBER_ID", "").strip()
    if not (api_key and assistant_id and phone_id):
        return False, {
            "error": "Desktop Vapi bridge not configured. Set VAPI_API_KEY, VAPI_ASSISTANT_ID, and VAPI_PHONE_NUMBER_ID.",
            "vapi_ready": False,
        }
    body = {
        "assistantId": assistant_id,
        "phoneNumberId": phone_id,
        "customer": {"number": number},
        "assistantOverrides": {"variableValues": {"callGoal": goal}},
    }
    req = urllib.request.Request(
        "https://api.vapi.ai/call",
        data=json.dumps(body).encode("utf-8"),
        headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=25) as resp:
        res = json.loads(resp.read().decode("utf-8"))
    return True, {"ok": True, "call_id": res.get("id", ""), "status": res.get("status", "requested")}


def mount_mobile_api(app: "FastAPI", auth_fn: Callable[["Request"], bool], server: Any) -> None:
    """Attach /api/mobile/* routes to an existing DashboardServer FastAPI app."""

    def _auth_or_query(req: Request) -> bool:
        if auth_fn(req):
            return True
        tok = (req.query_params.get("token") or "").strip()
        return bool(tok) and tok in getattr(server, "_tokens", set())

    @app.get("/api/mobile/pair")
    async def mobile_pair_handoff(req: Request, key: str = ""):
        import html
        from fastapi.responses import HTMLResponse
        base = str(req.base_url).rstrip("/")
        safe_k = re.sub(r"[^A-Za-z0-9]", "", key)[:12].upper()
        deep = f"pai://connect?url={urllib.parse.quote(base, safe='')}&key={safe_k}"
        safe_base = html.escape(base, quote=True)
        safe_deep = html.escape(deep, quote=True)
        return HTMLResponse(
            f"<!doctype html><html><head><meta name='viewport' content='width=device-width'>"
            f"<title>Pair PAI Compact OS</title></head>"
            f"<body style='background:#050b16;color:#e6f6ff;font-family:sans-serif;text-align:center;padding:48px 20px'>"
            f"<h2 style='color:#00d4ff'>PAI Compact OS</h2>"
            f"<p>Server: <code>{safe_base}</code></p>"
            f"<p>Key: <strong style='font-size:22px;letter-spacing:4px;color:#ffbd61'>{safe_k or 'SEE PC TERMINAL'}</strong></p>"
            f"<a href='{safe_deep}' style='display:inline-block;margin-top:20px;padding:14px 26px;border-radius:14px;"
            f"background:#00d4ff;color:#02101a;text-decoration:none;font-weight:bold'>OPEN IN PAI COMPACT OS APP</a>"
            f"</body></html>"
        )

    @app.get("/api/mobile/update/info")
    async def mobile_update_info(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        info = await asyncio.to_thread(_latest_android_apk)
        if not info:
            return JSONResponse({"ok": False, "error": "No compiled PAI-HoloOS-dev.apk found on desktop."}, status_code=404)
        return JSONResponse({
            "ok": True,
            "filename": info["filename"],
            "version_code": info["version_code"],
            "version_name": info["version_name"],
            "size": info["size"],
            "sha256": info["sha256"],
            "built_at": info["built_at"],
            "download_url": "/api/mobile/update/apk",
        })

    @app.get("/api/mobile/update/apk")
    async def mobile_update_apk(req: Request):
        if not _auth_or_query(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        info = await asyncio.to_thread(_latest_android_apk)
        if not info:
            return JSONResponse({"error": "APK not found"}, status_code=404)
        return FileResponse(
            info["path"],
            filename=info["filename"],
            media_type="application/vnd.android.package-archive",
            headers={"X-SHA256": info["sha256"]},
        )

    @app.get("/api/mobile/ping")
    async def mobile_ping():
        return JSONResponse({
            "ok": True,
            "app": "PAI",
            "version": "compact-1.0",
            "host": platform.node(),
            "ip": getattr(server, "_ip", "127.0.0.1"),
            "vapi_ready": _check_vapi_ready(),
        })

    @app.get("/api/mobile/status")
    async def mobile_status(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        from actions.background_monitor import list_monitors
        from actions.system_monitor import get_system_status

        stats = await asyncio.to_thread(get_system_status)
        imgs = await asyncio.to_thread(_allowed_images)
        return JSONResponse({
            "ok": True,
            "system": stats,
            "monitors_count": len(list_monitors()),
            "images_count": len(imgs),
            "reminders_count": len(_load_reminders()),
            "vapi_ready": _check_vapi_ready(),
            "host": platform.node(),
        })

    @app.get("/api/mobile/brief")
    async def mobile_brief(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)

        def _build() -> dict[str, Any]:
            from actions import background_monitor as bm
            from actions.system_monitor import get_system_status
            from actions.web_search import _ddg_news

            stats = get_system_status()
            headlines = []
            try:
                headlines = _ddg_news("top technology and world news today", max_results=6)
            except Exception:
                pass
            imgs = _allowed_images()[:6]
            return {
                "ok": True,
                "host": platform.node(),
                "generated_at": time.strftime("%Y-%m-%d %H:%M"),
                "system": stats,
                "headlines": [
                    {
                        "title": h.get("title", ""),
                        "source": h.get("source", ""),
                        "url": h.get("url", ""),
                    }
                    for h in headlines
                ],
                "monitors": bm.list_monitors(),
                "reminders": _load_reminders()[:6],
                "recent_images": [{"name": i["name"], "label": i["label"]} for i in imgs],
            }

        return JSONResponse(await asyncio.to_thread(_build))

    @app.post("/api/mobile/weather")
    async def mobile_weather(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        city = str(body.get("city") or "").strip()
        lat = body.get("lat")
        lon = body.get("lon")

        def _run() -> dict[str, Any]:
            from actions import weather_report as wr

            place = city or "Local GPS"
            if lat is not None and lon is not None:
                f_lat, f_lon = float(lat), float(lon)
            else:
                geo = wr._geocode_city(city) if city else None
                if geo is None:
                    loc = wr.get_current_location()
                    if not loc:
                        return {"ok": False, "error": "Could not resolve location."}
                    f_lat, f_lon = float(loc["latitude"]), float(loc["longitude"])
                    place = loc.get("city") or loc.get("label") or "Current Location"
                else:
                    f_lat, f_lon, place = geo
            data = wr._fetch_open_meteo(f_lat, f_lon)
            if not data:
                return {"ok": False, "error": "Open-Meteo weather lookup failed."}
            return {
                "ok": True,
                "place": place,
                "lat": f_lat,
                "lon": f_lon,
                "alerts": _weather_alerts(data),
                "current": data.get("current") or {},
                "daily": data.get("daily") or {},
                "summary": wr._format_card(place, data, {"latitude": f_lat, "longitude": f_lon}),
            }

        return JSONResponse(await asyncio.to_thread(_run))

    @app.post("/api/mobile/search")
    async def mobile_search(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        query = str(body.get("query") or "").strip()
        mode = str(body.get("mode") or "general").strip().lower()
        if not query:
            return JSONResponse({"ok": False, "error": "Query required."}, status_code=400)

        def _run() -> dict[str, Any]:
            from actions import web_search as ws

            if mode == "news":
                items = ws._ddg_news(query, max_results=8)
                return {
                    "ok": True,
                    "mode": "news",
                    "results": [
                        {
                            "title": x.get("title", ""),
                            "snippet": x.get("snippet", ""),
                            "source": x.get("source", ""),
                            "url": x.get("url", ""),
                        }
                        for x in items
                    ],
                    "summary": "",
                }
            if mode == "deep":
                summary = ws._research(query)
                items = ws._ddg_search(query, max_results=6)
                return {
                    "ok": True,
                    "mode": "deep",
                    "summary": summary,
                    "results": [
                        {
                            "title": x.get("title", ""),
                            "snippet": x.get("snippet", x.get("body", "")),
                            "url": x.get("href", x.get("url", "")),
                        }
                        for x in items
                    ],
                }
            items = ws._ddg_search(query, max_results=8)
            return {
                "ok": True,
                "mode": "general",
                "summary": "",
                "results": [
                    {
                        "title": x.get("title", ""),
                        "snippet": x.get("snippet", x.get("body", "")),
                        "url": x.get("href", x.get("url", "")),
                    }
                    for x in items
                ],
            }

        return JSONResponse(await asyncio.to_thread(_run))

    @app.post("/api/mobile/flights")
    async def mobile_flights(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        origin = str(body.get("origin") or "").strip().upper()
        dest = str(body.get("destination") or "").strip().upper()
        date_raw = str(body.get("date") or "").strip()
        ret_raw = str(body.get("return_date") or "").strip()
        passengers = max(1, int(body.get("passengers") or 1))
        if not origin or not dest:
            return JSONResponse({"ok": False, "error": "Origin and destination required."}, status_code=400)

        def _run() -> dict[str, Any]:
            from actions import flight_finder as ff
            from actions.web_search import _ddg_search

            dep = ff._parse_date(date_raw) if date_raw else time.strftime("%Y-%m-%d")
            ret = ff._parse_date(ret_raw) if ret_raw else None
            g_url = ff._build_google_flights_url(origin, dest, dep, ret, passengers)
            q = f"flights from {origin} to {dest} {dep}"
            results = []
            try:
                results = _ddg_search(q, max_results=5)
            except Exception:
                pass
            return {
                "ok": True,
                "origin": origin,
                "destination": dest,
                "date": dep,
                "return_date": ret or "",
                "google_flights_url": g_url,
                "results": [
                    {
                        "title": x.get("title", ""),
                        "snippet": x.get("snippet", x.get("body", "")),
                        "url": x.get("href", x.get("url", "")),
                    }
                    for x in results
                ],
            }

        return JSONResponse(await asyncio.to_thread(_run))

    @app.post("/api/mobile/message")
    async def mobile_message(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        if not body.get("confirmed"):
            return JSONResponse({"ok": False, "error": "Explicit user confirmation required."}, status_code=400)
        plat = str(body.get("platform") or "whatsapp").strip().lower()
        receiver = str(body.get("receiver") or "").strip()
        msg = str(body.get("message") or "").strip()
        if not receiver or not msg:
            return JSONResponse({"ok": False, "error": "Receiver and message required."}, status_code=400)

        def _run() -> str:
            from actions.send_message import send_message

            return send_message(parameters={
                "platform": plat,
                "receiver": receiver,
                "message": msg,
            })

        res = await asyncio.to_thread(_run)
        return JSONResponse({"ok": True, "result": res})

    @app.post("/api/mobile/power")
    async def mobile_power(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        action = str(body.get("action") or "").strip().lower()
        if action not in _POWER_CONFIRM_ACTIONS:
            return JSONResponse({"ok": False, "error": "Unsupported power action."}, status_code=400)
        if not body.get("confirmed"):
            return JSONResponse({"ok": False, "error": "Explicit confirmation required."}, status_code=400)
        ok, msg = await asyncio.to_thread(_execute_power, action)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 400)

    @app.post("/api/mobile/media")
    async def mobile_media(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        action = str(body.get("action") or "").strip().lower()
        ok, msg = await asyncio.to_thread(_execute_media, action)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 400)

    @app.get("/api/mobile/images")
    async def mobile_images(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        imgs = await asyncio.to_thread(_allowed_images)
        return JSONResponse({
            "ok": True,
            "images": [
                {
                    "name": i["name"],
                    "label": i["label"],
                    "kind": i["kind"],
                    "created_at": i["created_at"],
                    "size": i["size"],
                    "url": f"/api/mobile/images/file?name={urllib.parse.quote(i['name'])}",
                }
                for i in imgs
            ],
        })

    @app.get("/api/mobile/images/file")
    async def mobile_image_file(req: Request, name: str = ""):
        if not _auth_or_query(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        safe = Path(name).name
        if not safe:
            return JSONResponse({"error": "Missing name"}, status_code=400)
        for item in await asyncio.to_thread(_allowed_images):
            if item["name"] == safe:
                p = Path(item["path"])
                if p.is_file():
                    return FileResponse(str(p))
        return JSONResponse({"error": "Image not found"}, status_code=404)

    @app.post("/api/mobile/images/generate")
    async def mobile_image_generate(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        prompt = str(body.get("prompt") or "").strip()
        if not prompt:
            return JSONResponse({"ok": False, "error": "Prompt required."}, status_code=400)

        def _run() -> dict[str, Any]:
            from core.holo_3d_viewer import generate_holo_image

            out_path, mode = generate_holo_image(prompt)
            p = Path(str(out_path))
            return {
                "ok": True,
                "name": p.name,
                "label": prompt[:60],
                "mode": mode,
                "url": f"/api/mobile/images/file?name={urllib.parse.quote(p.name)}",
            }

        return JSONResponse(await asyncio.to_thread(_run))

    @app.get("/api/mobile/monitors")
    async def mobile_monitors_get(req: Request, check: int = 0):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)

        def _run() -> dict[str, Any]:
            from actions import background_monitor as bm

            alerts = bm.check_all() if check else []
            return {"ok": True, "topics": bm.list_monitors(), "alerts": alerts}

        return JSONResponse(await asyncio.to_thread(_run))

    @app.post("/api/mobile/monitors")
    async def mobile_monitors_add(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        topic = str(body.get("topic") or "").strip()
        from actions import background_monitor as bm

        msg = await asyncio.to_thread(bm.add_monitor, topic)
        return JSONResponse({"ok": True, "message": msg, "topics": bm.list_monitors()})

    @app.delete("/api/mobile/monitors")
    async def mobile_monitors_del(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        topic = str(body.get("topic") or "").strip()
        from actions import background_monitor as bm

        msg = await asyncio.to_thread(bm.remove_monitor, topic)
        return JSONResponse({"ok": True, "message": msg, "topics": bm.list_monitors()})

    @app.get("/api/mobile/reminders")
    async def mobile_reminders_get(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        return JSONResponse({"ok": True, "reminders": _load_reminders()})

    @app.post("/api/mobile/reminders")
    async def mobile_reminders_add(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        text = str(body.get("text") or "").strip()
        when = str(body.get("when") or "").strip()
        if not text:
            return JSONResponse({"ok": False, "error": "Reminder text required."}, status_code=400)
        items = _load_reminders()
        entry = {
            "id": str(int(time.time() * 1000)),
            "text": text[:140],
            "when": when[:40],
            "done": False,
        }
        items.insert(0, entry)
        _save_reminders(items)
        return JSONResponse({"ok": True, "reminder": entry, "reminders": items})

    @app.post("/api/mobile/leetcode")
    async def mobile_leetcode(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        query = str(body.get("query") or "daily").strip()
        try:
            return JSONResponse(await asyncio.to_thread(_fetch_leetcode, query))
        except Exception as exc:
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=502)

    @app.post("/api/mobile/chat")
    async def mobile_chat(req: Request):
        """Main PAI Engine proxy using desktop PAI's real Gemini ladder, persona & memory."""
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        message = str(body.get("message") or "").strip()
        history = body.get("history") if isinstance(body.get("history"), list) else []
        device_ctx = str(body.get("device_context") or "").strip()
        if not message:
            return JSONResponse({"ok": False, "error": "Message required."}, status_code=400)

        def _run() -> dict[str, Any]:
            from core import gemini
            from memory.memory_manager import format_memory_for_prompt, load_memory

            mem_text = ""
            try:
                mem_text = format_memory_for_prompt(load_memory()) or ""
            except Exception:
                pass
            turns_txt = []
            for turn in history[-10:]:
                if isinstance(turn, dict):
                    role = str(turn.get("role") or "user").upper()
                    txt_val = str(turn.get("text") or "").strip()[:400]
                    if txt_val:
                        turns_txt.append(f"{role}: {txt_val}")
            sys_prompt = (
                "You are PAI (Practical Assistant Inside, also known as Prosenjit), created by Prosun Banerjee (probanjee), "
                "running in compact Android OS mode. Speak like a calm, experienced operator: concrete, direct, concise, "
                "no fluff or filler, match the user's language. "
                "If the user wants an immediate phone/desktop action, include ONE optional single-line tag at the very end:\n"
                "  [[ACTION:weather|city]]\n"
                "  [[ACTION:search|query|general_or_news_or_deep]]\n"
                "  [[ACTION:open_app|app_name]]\n"
                "  [[ACTION:reminder|text|minutes]]\n"
                "  [[ACTION:flights|ORIGIN|DEST|YYYY-MM-DD]]\n"
                "  [[ACTION:leetcode|query_or_daily]]\n"
                "  [[ACTION:media|play_pause_or_next_or_prev_or_vol_up_or_vol_down_or_mute]]\n"
                "  [[ACTION:image|prompt]]\n"
                "  [[ACTION:memory|key|value]]\n"
                "  [[ACTION:message|whatsapp_or_telegram|receiver|text]]\n"
                "  [[ACTION:brief]]\n"
                "Do NOT claim you placed a call, sent a message, or shut down the PC; those always require user confirmation."
            )
            prompt_parts = [sys_prompt]
            if mem_text:
                prompt_parts.append(f"[USER MEMORY]\n{mem_text[:1200]}")
            if device_ctx:
                prompt_parts.append(f"[LIVE ANDROID CONTEXT]\n{device_ctx[:500]}")
            if turns_txt:
                prompt_parts.append("[RECENT CHAT]\n" + "\n".join(turns_txt))
            prompt_parts.append(f"USER: {message}\nPAI:")
            full_prompt = "\n\n".join(prompt_parts)
            reply = gemini.text(full_prompt, tier=gemini.SMART).strip()
            return {"ok": True, "reply": reply, "engine": "desktop-gemini"}

        try:
            return JSONResponse(await asyncio.to_thread(_run))
        except Exception as exc:
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=502)

    @app.post("/api/mobile/call")
    async def mobile_call(req: Request):
        if not auth_fn(req):
            return JSONResponse({"error": "Unauthorized"}, status_code=401)
        body = await req.json()
        if not body.get("confirmed"):
            return JSONResponse({"ok": False, "error": "Explicit user confirmation required."}, status_code=400)
        number = str(body.get("number") or "").strip()
        goal = str(body.get("goal") or "").strip()
        try:
            ok, data = await asyncio.to_thread(_place_vapi_call, number, goal)
            return JSONResponse(data, status_code=200 if ok else 400)
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=502)


if __name__ == "__main__":
    import argparse
    import socket
    import uvicorn
    from dashboard.server import DashboardServer, PORT

    parser = argparse.ArgumentParser(description="Standalone PAI Compact OS mobile bridge")
    parser.add_argument("--port", type=int, default=PORT, help=f"TCP port to listen on (default: {PORT})")
    args = parser.parse_args()

    probe = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    try:
        probe.bind(("0.0.0.0", args.port))
        probe.close()
    except OSError:
        probe.close()
        print(f"[PAI Mobile Bridge] Port {args.port} is already in use.")
        print("  • If PAI Desktop is already running, restart it to load /api/mobile/* and press 'Remote Control' for the pairing key.")
        print(f"  • Or run standalone on another port:  python -m dashboard.mobile_api --port {args.port + 2}")
        raise SystemExit(1)

    srv = DashboardServer()
    key = srv.new_key(expiry_secs=3600)
    url = f"http://{srv._ip}:{args.port}"
    print(f"[PAI Mobile Bridge] App Server URL (NOT localhost): {url}")
    print(f"[PAI Mobile Bridge] One-time Pairing Key (60 min):  {key}")
    print(f"[PAI Mobile Bridge] In-App Deep Link:               pai://connect?url={url}&key={key}")
    print(f"[PAI Mobile Bridge] Browser Handoff to App:         {url}/api/mobile/pair?key={key}")
    if args.port != PORT:
        print(f"[PAI Mobile Bridge] Note: Allow TCP {args.port} inbound in Windows Firewall if your phone times out.")
    uvicorn.run(srv.app, host="0.0.0.0", port=args.port, log_level="warning")
