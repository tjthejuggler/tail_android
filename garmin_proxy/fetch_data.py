"""
Garmin Data Fetching Module (token-based)

Fetches the last N days of Garmin health metrics and caches them locally.

Authentication:
    Resumes from the OAuth tokens saved by auth_bridge.py (default token store:
    ~/.garminconnect). This performs NO login on a normal run, which is the key
    to avoiding Garmin's 429 rate limits (Garmin rate-limits logins, not reads).

    If the tokens are missing or expired, this script exits with a clear message
    telling you to re-run auth_bridge.py. It NEVER logs in on its own and never
    loops a browser - that is what got the account rate-limited before.

Rate limiting:
    Enforces a minimum 15-minute interval between fetches.

Local caching:
    All fetched data is written to garmin_cache.json in the shape:
        {"data": {"YYYY-MM-DD": {metrics...}}, "metadata": {...}}
    The application layer (app.py / the Android app) queries this cache, NOT the
    Garmin API directly.
"""

import os
import json
import time
import logging
import datetime
import argparse
import subprocess
import sys
from pathlib import Path
from typing import Dict, Any, Optional, List, Tuple

from garminconnect import (
    Garmin,
    GarminConnectAuthenticationError,
    GarminConnectTooManyRequestsError,
)
try:
    from garth.exc import GarthHTTPError
except Exception:  # pragma: no cover - garth internal layout may vary
    class GarthHTTPError(Exception):
        pass

# Load environment variables from .env file if present
env_path = Path(__file__).parent / ".env"
if env_path.exists():
    from dotenv import load_dotenv
    load_dotenv(env_path)

logging.basicConfig(level=logging.INFO, format="%(asctime)s - %(levelname)s - %(message)s")
logger = logging.getLogger(__name__)

# Configuration
CACHE_FILE = Path(__file__).parent / "garmin_cache.json"
LAST_FETCH_FILE = Path(__file__).parent / ".last_fetch_timestamp"
TOKEN_STORE = os.getenv("GARMINTOKENS", os.path.expanduser("~/.garminconnect"))
MIN_FETCH_INTERVAL_SECONDS = 15 * 60  # 15 minutes
DEFAULT_DAYS = 7
# Small polite delay between API calls within a single run.
INTER_REQUEST_DELAY = 1.0


class TokenExpiredError(Exception):
    """Raised when the saved OAuth tokens are missing or no longer valid."""


# --------------------------------------------------------------------------- #
# Rogue-process detection
# --------------------------------------------------------------------------- #
# The legacy garmin_fetcher.py logs in on every metric fetch. If it is still
# running (directly or via garmin-fetcher.service), it will keep the IP
# rate-limited so that even token-based reads start failing with 429.
ROGUE_PROCESS_PATTERNS = ["garmin_fetcher.py"]
ROGUE_SERVICES = ["garmin-fetcher.service"]


def _check_for_rogue_processes() -> List[str]:
    """
    Detect legacy fetcher processes/services that login on every run.

    Returns a list of human-readable warning strings. Non-fatal: the caller
    logs them as warnings but still attempts the fetch (token reads may still
    work even if the IP is partially limited).
    """
    warnings: List[str] = []

    try:
        result = subprocess.run(
            ["pgrep", "-af", "|".join(ROGUE_PROCESS_PATTERNS)],
            capture_output=True, text=True, timeout=5,
        )
        if result.returncode == 0 and result.stdout.strip():
            for line in result.stdout.strip().splitlines():
                if "pgrep" not in line and line.strip():
                    warnings.append(f"Rogue process: {line.strip()}")
    except Exception:
        pass

    for svc in ROGUE_SERVICES:
        try:
            result = subprocess.run(
                ["systemctl", "--user", "is-active", svc],
                capture_output=True, text=True, timeout=5,
            )
            if result.returncode == 0 and result.stdout.strip() == "active":
                warnings.append(
                    f"Rogue service '{svc}' is active. "
                    f"Stop it: systemctl --user stop {svc}"
                )
        except Exception:
            pass

    return warnings


# --------------------------------------------------------------------------- #
# Rate limiting (between whole fetch runs)
# --------------------------------------------------------------------------- #
def get_last_fetch_timestamp() -> Optional[float]:
    try:
        if LAST_FETCH_FILE.exists():
            return float(LAST_FETCH_FILE.read_text().strip())
    except Exception as e:
        logger.warning(f"Could not read last fetch timestamp: {e}")
    return None


def update_last_fetch_timestamp() -> None:
    try:
        LAST_FETCH_FILE.write_text(str(time.time()))
    except Exception as e:
        logger.warning(f"Could not write last fetch timestamp: {e}")


def can_fetch_now() -> bool:
    last_fetch = get_last_fetch_timestamp()
    if last_fetch is None:
        return True
    elapsed = time.time() - last_fetch
    if elapsed < MIN_FETCH_INTERVAL_SECONDS:
        remaining = int(MIN_FETCH_INTERVAL_SECONDS - elapsed)
        logger.info(f"Rate limit active. Next fetch allowed in {remaining} seconds.")
        return False
    return True


# --------------------------------------------------------------------------- #
# Cache
# --------------------------------------------------------------------------- #
def load_cache() -> Dict[str, Any]:
    try:
        if CACHE_FILE.exists():
            with open(CACHE_FILE, "r") as f:
                return json.load(f)
    except Exception as e:
        logger.warning(f"Could not load cache: {e}")
    return {"data": {}, "metadata": {}}


def save_cache(data: Dict[str, Any]) -> None:
    try:
        with open(CACHE_FILE, "w") as f:
            json.dump(data, f, indent=2)
        logger.info(f"Cache saved to {CACHE_FILE}")
    except Exception as e:
        logger.error(f"Could not save cache: {e}")


# --------------------------------------------------------------------------- #
# Authentication (resume only - never login here)
# --------------------------------------------------------------------------- #
def get_client() -> Garmin:
    """
    Build a Garmin client by resuming from the saved token store.

    No credentials are passed, so the fork CANNOT silently log in: if the saved
    tokens are missing/expired it raises (we surface that as TokenExpiredError),
    which is exactly what keeps this script from triggering login rate limits.
    """
    if not Path(TOKEN_STORE).exists():
        raise TokenExpiredError(
            f"No saved Garmin tokens at {TOKEN_STORE}. Run auth_bridge.py first."
        )
    try:
        client = Garmin()  # no email/password -> resume-only
        client.login(TOKEN_STORE)
        return client
    except GarminConnectTooManyRequestsError as e:
        # A token refresh got 429'd. Treat as transient, not a credential issue.
        raise TokenExpiredError(
            f"Garmin rate-limited the token refresh (429): {e}. "
            "Wait a while, then retry; if it persists, re-run auth_bridge.py."
        )
    except (
        GarminConnectAuthenticationError,
        GarthHTTPError,
        FileNotFoundError,
        KeyError,
    ) as e:
        raise TokenExpiredError(
            f"Saved Garmin tokens are invalid/expired ({e}). Re-run auth_bridge.py."
        )


# --------------------------------------------------------------------------- #
# Metric extraction
# --------------------------------------------------------------------------- #
def _safe(callable_fn, *args):
    """Call a Garmin API method, returning None on per-metric failure."""
    try:
        return callable_fn(*args)
    except Exception as e:
        logger.warning(f"Garmin API call {getattr(callable_fn, '__name__', callable_fn)} failed: {e}")
        return None


# Seconds → minutes for the four sleep-stage fields of dailySleepDTO, plus the
# two scalar sleep-context fields. Mirrors exactly what garmin_import.py reads
# out of the GDPR zip's sleepData.json (deepSleepSeconds, lightSleepSeconds,
# remSleepSeconds, awakeSleepSeconds, avgRespiration, avgSleepStress) so the
# live-captured values are on the same footing as the historical import.
_SLEEP_STAGE_FIELDS = (
    ("deepSleepSeconds", "deep_sleep_minutes"),
    ("lightSleepSeconds", "light_sleep_minutes"),
    ("remSleepSeconds", "rem_sleep_minutes"),
    ("awakeSleepSeconds", "awake_minutes"),
)


def extract_sleep_stages(sleep_dto: Dict[str, Any]) -> Dict[str, Any]:
    """Pull sleep-stage minutes + respiration / sleep stress out of dailySleepDTO.

    Returns only the keys that are present and > 0, so a night without a given
    stage simply leaves the cache value unset rather than writing a 0 (which
    TailCue treats as "not measured" for these metrics).

    Field names verified against the LIVE API (2026-12-07 probe), which differ
    from the GDPR zip's names: the sleep DTO carries ``averageRespirationValue``
    (the zip's sleepData.json calls it ``averageRespiration``). ``avgRespiration``
    is still accepted as an alias in case a firmware build uses it.
    """
    out: Dict[str, Any] = {}
    resp = sleep_dto.get("averageRespirationValue")
    if resp is None:
        resp = sleep_dto.get("avgRespiration")
    if isinstance(resp, (int, float)) and resp > 0:
        out["respiration_rate"] = int(round(float(resp)))
    for src, dst in _SLEEP_STAGE_FIELDS:
        secs = sleep_dto.get(src)
        if isinstance(secs, (int, float)) and secs > 0:
            out[dst] = int(secs) // 60
    stress = sleep_dto.get("avgSleepStress")
    if isinstance(stress, (int, float)) and stress > 0:
        out["sleep_stress"] = int(stress)
    return out


def fetch_daily_metrics(client: Garmin, date_str: str) -> Dict[str, Any]:
    """
    Fetch all available health metrics for a single date.

    Uses the same field paths already validated by the repo's garmin_fetcher.py.
    """
    metrics: Dict[str, Any] = {
        "date": date_str,
        "vo2_max": None,
        "resting_hr": None,
        "min_hr": None,
        "max_hr": None,
        "hrv_last_night": None,
        "sleep_score": None,
        "sleep_duration_minutes": None,
        # Sleep stages (minutes) + overnight respiration / sleep stress. These
        # were previously ONLY available from a one-off GDPR zip import; the
        # live get_sleep_data response carries the same seconds fields, so
        # they are now captured continuously (no extra API call for stages).
        "deep_sleep_minutes": None,
        "light_sleep_minutes": None,
        "rem_sleep_minutes": None,
        "awake_minutes": None,
        "respiration_rate": None,
        "sleep_stress": None,
        "spo2_sleep": None,
        "spo2_daily": None,
        "fitness_age": None,
        "hrv_weekly_avg": None,
        "steps": None,
        "altitude_ascent_meters": None,
        "distance_meters": None,
        "calories": None,
        "active_minutes": None,
        "floors_climbed": None,
        "stress_score": None,
    }

    # --- get_stats_and_body covers several fields in one call ---
    stats = _safe(client.get_stats_and_body, date_str)
    if isinstance(stats, dict):
        if stats.get("restingHeartRate") is not None:
            metrics["resting_hr"] = int(stats["restingHeartRate"])
        if stats.get("totalSteps") is not None:
            metrics["steps"] = int(stats["totalSteps"])
        elif stats.get("steps") is not None:
            metrics["steps"] = int(stats["steps"])
        # Garmin exposes daily ascent as floorsAscendedInMeters (meters climbed).
        ascent = stats.get("floorsAscendedInMeters")
        if ascent is None:
            ascent = stats.get("elevationGain")  # legacy/fallback field name
        if ascent is not None:
            metrics["altitude_ascent_meters"] = int(ascent)
        if stats.get("totalDistanceMeters") is not None:
            metrics["distance_meters"] = int(stats["totalDistanceMeters"])
        elif stats.get("distance") is not None:
            metrics["distance_meters"] = int(stats["distance"])
        if stats.get("totalKilocalories") is not None:
            metrics["calories"] = int(stats["totalKilocalories"])
        elif stats.get("calories") is not None:
            metrics["calories"] = int(stats["calories"])
        # Active minutes = moderate + vigorous intensity minutes
        moderate = stats.get("moderateIntensityMinutes") or 0
        vigorous = stats.get("vigorousIntensityMinutes") or 0
        if moderate is not None or vigorous is not None:
            metrics["active_minutes"] = int((moderate or 0) + (vigorous or 0))
        if stats.get("floorsAscended") is not None:
            metrics["floors_climbed"] = int(stats["floorsAscended"])
        elif stats.get("floorsClimbed") is not None:
            metrics["floors_climbed"] = int(stats["floorsClimbed"])
    time.sleep(INTER_REQUEST_DELAY)

    # --- VO2 max: prefer the dedicated max-metrics endpoint, fall back to
    # the training-status payload (field paths validated by garmin_fetcher.py) ---
    max_metrics = _safe(client.get_max_metrics, date_str)
    if isinstance(max_metrics, list) and max_metrics:
        entry = max_metrics[0]
        if isinstance(entry, dict):
            generic = entry.get("generic")
            if isinstance(generic, dict) and generic.get("vo2MaxValue") is not None:
                metrics["vo2_max"] = generic["vo2MaxValue"]
    if metrics["vo2_max"] is None:
        training = _safe(client.get_training_status, date_str)
        if isinstance(training, dict):
            vo2_node = training.get("mostRecentVO2Max")
            if isinstance(vo2_node, dict):
                generic = vo2_node.get("generic")
                if isinstance(generic, dict) and generic.get("vo2MaxValue") is not None:
                    metrics["vo2_max"] = generic["vo2MaxValue"]
    time.sleep(INTER_REQUEST_DELAY)

    # --- Sleep: score + duration + last night's HRV ---
    # The SAME response also carries the per-minute sleep pulse-ox series
    # (wellnessEpochSPO2DataDTOList, 60 s epochs with spo2Reading +
    # readingConfidence) and its summary (wellnessSpO2SleepSummaryDTO).
    # Extracting it here costs no extra Garmin call; it is stored under its
    # own "spo2_night" key (see extract_spo2_night) for consumers that want
    # the full overnight curve, not just the nightly average.
    sleep_data = _safe(client.get_sleep_data, date_str)
    if isinstance(sleep_data, dict):
        if sleep_data.get("avgOvernightHrv") is not None:
            metrics["hrv_last_night"] = int(sleep_data["avgOvernightHrv"])
        spo2_night = extract_spo2_night(sleep_data, date_str)
        if spo2_night is not None:
            metrics["spo2_night"] = spo2_night
        sleep_dto = sleep_data.get("dailySleepDTO")
        if isinstance(sleep_dto, dict):
            # sleepTimeSeconds is total time asleep (deep + light + REM,
            # excluding awake time) — the same figure Garmin's own sleep
            # widget shows as the night's sleep length.
            sleep_seconds = sleep_dto.get("sleepTimeSeconds")
            if sleep_seconds is not None and sleep_seconds > 0:
                metrics["sleep_duration_minutes"] = int(sleep_seconds) // 60
            scores = sleep_dto.get("sleepScores")
            if isinstance(scores, dict):
                overall = scores.get("overall")
                if isinstance(overall, dict) and overall.get("value") is not None:
                    metrics["sleep_score"] = int(overall["value"])
            metrics.update(extract_sleep_stages(sleep_dto))
    time.sleep(INTER_REQUEST_DELAY)

    # --- Respiration: average overnight breathing rate ---
    # Only asked for when the sleep payload above did NOT already carry
    # avgRespiration (saves one call per night on firmware that does include
    # it). The dedicated endpoint is the fallback, never an override. Accept
    # both the flat shape and the nested respirationSummary shape.
    if metrics.get("respiration_rate") is None:
        resp_data = _safe(client.get_respiration_data, date_str)
        if isinstance(resp_data, dict):
            # avgSleepRespirationValue = overnight average (what the GDPR import
            # stored as RESPIRATION_RATE). Do NOT use avgWakingRespirationValue.
            avg_resp = (resp_data.get("avgSleepRespirationValue")
                        or resp_data.get("avgRespiration"))
            if avg_resp is not None:
                metrics["respiration_rate"] = int(round(float(avg_resp)))
        time.sleep(INTER_REQUEST_DELAY)

    # --- HRV weekly average ---
    hrv_payload = _safe(client.get_hrv_data, date_str)
    if isinstance(hrv_payload, dict):
        hrv_summary = hrv_payload.get("hrvSummary", {}) or {}
        weekly_avg = hrv_summary.get("weeklyAvg") or hrv_summary.get("7DayAvg")
        if weekly_avg is None:
            baseline = hrv_payload.get("baseline", {}) or {}
            history = baseline.get("baselineHistory", []) or []
            recent = [
                e.get("lastNightAvg")
                for e in history[-7:]
                if isinstance(e, dict) and e.get("lastNightAvg") is not None
            ]
            if recent:
                weekly_avg = sum(recent) // len(recent)
        if weekly_avg is not None:
            metrics["hrv_weekly_avg"] = int(weekly_avg)
    time.sleep(INTER_REQUEST_DELAY)

    # --- Heart rate: min and max ---
    heart_data = _safe(client.get_heart_rates, date_str)
    if isinstance(heart_data, dict):
        if heart_data.get("minHeartRate") is not None:
            metrics["min_hr"] = int(heart_data["minHeartRate"])
        if heart_data.get("maxHeartRate") is not None:
            metrics["max_hr"] = int(heart_data["maxHeartRate"])
    time.sleep(INTER_REQUEST_DELAY)

    # --- Stress: average daily stress score ---
    stress_data = _safe(client.get_all_day_stress, date_str)
    if isinstance(stress_data, dict):
        if stress_data.get("avgStressLevel") is not None:
            metrics["stress_score"] = int(stress_data["avgStressLevel"])
    time.sleep(INTER_REQUEST_DELAY)

    # --- SpO2 (pulse oximetry) ---
    # Garmin's daily spo2 endpoint reports TWO independent averages, and the
    # watch setting decides which are populated:
    #   spo2_sleep  = avgSleepSpO2  — average over the sleep the user WOKE FROM
    #                on this calendar day ("Pulse Ox - During Sleep"). Same
    #                attribution as sleep_score, so it lands on the same grid day.
    #   spo2_daily  = averageSpO2   — average across ALL readings of the day
    #                ("Pulse Ox - All Day"); the figure that makes sense as an
    #                any-time / daytime habit.
    # They are deliberately NOT mixed: a sleep-only night must not be reported
    # as a daily average and vice versa. Either is null until the matching
    # setting has been enabled and a reading synced, which simply leaves that
    # day without a value. Stored as plain percentages (90-100 typical).
    spo2_data = _safe(client.get_spo2_data, date_str)
    if isinstance(spo2_data, dict):
        avg_sleep_spo2 = spo2_data.get("avgSleepSpO2")
        if avg_sleep_spo2 is not None:
            metrics["spo2_sleep"] = int(round(float(avg_sleep_spo2)))
        avg_daily_spo2 = spo2_data.get("averageSpO2")
        if avg_daily_spo2 is not None:
            metrics["spo2_daily"] = int(round(float(avg_daily_spo2)))
    time.sleep(INTER_REQUEST_DELAY)

    logger.info(f"Fetched metrics for {date_str}")
    return metrics


def extract_spo2_night(sleep_data: Dict[str, Any], date_str: str) -> Optional[Dict[str, Any]]:
    """Pull the overnight SpO2 curve out of a get_sleep_data() response.

    Garmin attributes a night to the calendar day the user WOKE on — the same
    convention as sleep_score — so ``date_str`` is the wake-up morning and the
    series normally starts the previous evening.

    Returns None when the watch did not record pulse ox that night (no epoch
    rows), so the day simply carries no curve. Otherwise::

        {
          "date": "2026-12-01",
          "start_gmt": "2026-11-30T15:09:00",   # first epoch
          "end_gmt":   "2026-11-30T22:56:00",   # last epoch
          "epoch_s": 60,
          "avg": 94.0, "lowest": 83, "highest": 99, "hr_avg": 46.0,
          "sleep_start_gmt": ..., "sleep_end_gmt": ...,
          "samples": [[ms_epoch_gmt, spo2, confidence], ...]   # sorted by time
        }

    ``confidence`` is Garmin's readingConfidence (higher = better; ~0-70).
    Timestamps are epoch milliseconds (UTC) so consumers need no timezone
    handling of Garmin's "GMT" strings.
    """
    rows = sleep_data.get("wellnessEpochSPO2DataDTOList")
    if not isinstance(rows, list) or not rows:
        return None

    samples: List[List[Any]] = []
    for r in rows:
        if not isinstance(r, dict):
            continue
        ts = _garmin_gmt_to_epoch_ms(r.get("epochTimestamp"))
        val = r.get("spo2Reading")
        if ts is None or not isinstance(val, (int, float)):
            continue
        conf = r.get("readingConfidence")
        samples.append([int(ts), int(round(float(val))),
                        int(conf) if isinstance(conf, (int, float)) else None])
    if not samples:
        return None
    samples.sort(key=lambda s: s[0])

    summary = sleep_data.get("wellnessSpO2SleepSummaryDTO")
    summary = summary if isinstance(summary, dict) else {}
    dto = sleep_data.get("dailySleepDTO")
    dto = dto if isinstance(dto, dict) else {}

    def _num(x: Any) -> Optional[float]:
        return float(x) if isinstance(x, (int, float)) else None

    def _iso_ms(x: Any) -> Optional[int]:
        # dailySleepDTO carries epoch-ms ints; the summary DTO carries
        # Garmin "GMT" strings — accept both.
        if isinstance(x, (int, float)):
            return int(x)
        return _garmin_gmt_to_epoch_ms(x)

    values = [s[1] for s in samples]
    epoch_s = rows[0].get("epochDuration") if isinstance(rows[0], dict) else None

    def _first(*vals: Any) -> Optional[float]:
        for v in vals:
            if v is not None:
                return v
        return None

    return {
        "date": date_str,
        "start_gmt": samples[0][0],
        "end_gmt": samples[-1][0],
        "epoch_s": int(epoch_s) if isinstance(epoch_s, (int, float)) else 60,
        # Garmin's own summary figures when present, else computed from the
        # series so consumers always get a consistent set.
        "avg": _first(_num(summary.get("averageSPO2")), sum(values) / len(values)),
        "lowest": _first(_num(summary.get("lowestSPO2")), float(min(values))),
        "highest": _first(_num(dto.get("highestSpO2Value")), float(max(values))),
        "hr_avg": _num(summary.get("averageSpO2HR")),
        "sleep_start_gmt": _iso_ms(dto.get("sleepStartTimestampGMT")),
        "sleep_end_gmt": _iso_ms(dto.get("sleepEndTimestampGMT")),
        "samples": samples,
    }


def backfill_spo2(dates: List[str]) -> int:
    """(Re)fetch only the overnight SpO2 curve for [dates] and merge it in.

    Used to populate ``spo2_night`` for nights recorded before the series was
    captured, or when the regular fetch ran before the watch had synced its
    sleep pulse ox. Each date costs exactly one get_sleep_data call.
    """
    client = get_client()
    cache = load_cache()
    cache.setdefault("data", {})
    written = 0
    for date_str in dates:
        try:
            sleep_data = client.get_sleep_data(date_str)
        except Exception as e:  # keep going: one bad day must not stop the rest
            logger.warning(f"spo2 backfill {date_str}: get_sleep_data failed: {e}")
            continue
        night = extract_spo2_night(sleep_data, date_str)
        if night is None:
            logger.info(f"spo2 backfill {date_str}: no pulse-ox series")
            continue
        day = cache["data"].setdefault(date_str, {"date": date_str})
        day["spo2_night"] = night
        written += 1
        logger.info(
            f"spo2 backfill {date_str}: {len(night['samples'])} epochs, "
            f"avg {night['avg']:.1f}, low {night['lowest']:.0f}"
        )
        time.sleep(INTER_REQUEST_DELAY)
    if written:
        save_cache(cache)
    logger.info(f"spo2 backfill done: {written} night(s) written")
    return 0


def backfill_sleep(dates: List[str]) -> int:
    """(Re)fetch sleep stages / respiration / sleep-stress for [dates] and merge.

    Used to close the 2026-08-22..2026-12 gap: those six metrics were only ever
    populated from a one-off GDPR zip import, so they stopped when that dump
    was frozen. Costs one get_sleep_data + (if needed) one get_respiration_data
    call per date. Only the stage keys are written, so every other metric on
    the day is left untouched, and a night with no stage data changes nothing.
    """
    client = get_client()
    cache = load_cache()
    cache.setdefault("data", {})
    written = 0
    for date_str in dates:
        day = cache["data"].get(date_str)
        if day is None:
            # No row at all: the regular fetch never covered this day. Create a
            # minimal one so the stages have somewhere to land.
            day = cache["data"][date_str] = {"date": date_str}
        stages: Dict[str, Any] = {}
        try:
            sleep_data = client.get_sleep_data(date_str)
            sleep_dto = sleep_data.get("dailySleepDTO") if isinstance(sleep_data, dict) else None
            if isinstance(sleep_dto, dict):
                stages.update(extract_sleep_stages(sleep_dto))
        except Exception as e:  # keep going: one bad day must not stop the rest
            logger.warning(f"sleep backfill {date_str}: get_sleep_data failed: {e}")
        time.sleep(INTER_REQUEST_DELAY)
        if "respiration_rate" not in stages:
            try:
                resp = client.get_respiration_data(date_str)
                avg = None
                if isinstance(resp, dict):
                    avg = (resp.get("avgSleepRespirationValue")
                           or resp.get("avgRespiration"))
                if avg is not None:
                    stages["respiration_rate"] = int(round(float(avg)))
            except Exception as e:
                logger.warning(f"sleep backfill {date_str}: get_respiration_data failed: {e}")
            time.sleep(INTER_REQUEST_DELAY)
        if stages:
            day.update(stages)
            written += 1
            logger.info(f"sleep backfill {date_str}: {stages}")
        else:
            logger.info(f"sleep backfill {date_str}: no stage data")
    if written:
        cache.setdefault("metadata", {})["last_updated"] = datetime.datetime.now().isoformat()
        save_cache(cache)
    logger.info(f"sleep backfill done: {written} day(s) written")
    return 0


_GARMIN_GMT_FMT = "%Y-%m-%dT%H:%M:%S"


def _garmin_gmt_to_epoch_ms(value: Any) -> Optional[int]:
    """Garmin "2026-11-30T15:09:00.0" (already UTC) -> epoch milliseconds."""
    if not isinstance(value, str) or not value:
        return None
    try:
        dt = datetime.datetime.strptime(value[:19], _GARMIN_GMT_FMT)
        return int(dt.replace(tzinfo=datetime.timezone.utc).timestamp() * 1000)
    except ValueError:
        return None


def fetch_fitness_age(client: Garmin, date_str: str) -> Optional[int]:
    """Fitness age may be unsupported on some devices/accounts."""
    data = _safe(client.get_fitnessage_data, date_str)
    if isinstance(data, dict) and data.get("fitnessAge") is not None:
        # Garmin returns fitness age as decimal (e.g., 37.03692930253995)
        # Store as hundredths of a year (e.g., 3704 for 37.04) to preserve 2 decimal places
        return int(round(float(data["fitnessAge"]) * 100))
    return None


def fetch_vo2_precise(client: Garmin, start_date: str, end_date: str) -> Dict[str, float]:
    """Fetch the PRECISE (one-decimal) VO2max history via Garmin's GraphQL
    gateway — the same request the Connect web VO2max card makes.

    The REST endpoints (maxmet/daily, trainingstatus) only expose the rounded
    integer (vo2MaxValue); the precise value lives behind
    ``query{vo2MaxScalar(startDate:..., endDate:...)}`` as
    ``generic.vo2MaxPreciseValue`` (documented in python-garminconnect's
    docs/graphql_operations.md). One call covers the whole range, so this is
    cheaper and more rate-limit-friendly than per-day REST calls.

    Returns {"YYYY-MM-DD": 47.5} keyed by each day's calendarDate. Days
    without a recorded change are simply absent (Garmin only emits rows when
    the value changes/reports).
    """
    query = (
        "query{vo2MaxScalar(startDate:\"" + start_date + "\", "
        "endDate:\"" + end_date + "\")}"
    )
    try:
        resp = client.query_garmin_graphql({"query": query})
    except Exception as e:
        logger.warning(f"GraphQL vo2MaxScalar failed: {e}")
        return {}

    rows = ((resp or {}).get("data") or {}).get("vo2MaxScalar")
    if isinstance(rows, str):  # some gateways return the scalar as JSON text
        try:
            import json as _json
            rows = _json.loads(rows)
        except Exception:
            return {}
    if not isinstance(rows, list):
        return {}

    out: Dict[str, float] = {}
    for row in rows:
        if not isinstance(row, dict):
            continue
        generic = row.get("generic")
        if not isinstance(generic, dict):
            continue
        date = generic.get("calendarDate")
        value = generic.get("vo2MaxPreciseValue")
        if isinstance(date, str) and len(date) >= 10 and isinstance(value, (int, float)):
            out[date[:10]] = float(value)
    if out:
        logger.info(f"Precise VO2max for {len(out)} day(s): "
                    f"{sorted(out.items())[-1][1]} latest")
    return out


# --------------------------------------------------------------------------- #
# Activity-type minutes (run / bike / swim)
# --------------------------------------------------------------------------- #
# Garmin's activitylist endpoint returns every recorded activity with an
# activityType.typeKey (e.g. "running", "road_biking", "lap_swimming") and a
# duration in seconds. We fetch the whole date range in ONE paginated call and
# bucket the durations by sport, which is far cheaper than a per-day / per-type
# alternative and keeps us well within Garmin's rate limits.


def _categorise_activity(type_key: str) -> Optional[str]:
    """Map a Garmin activityType.typeKey to one of our minute buckets.

    Returns "run_minutes", "bike_minutes", "swim_minutes", or None.
    Substring matching covers the many Garmin sub-types (trail_running,
    mountain_biking, open_water_swimming, virtual_run, etc.) without needing
    an exhaustive hard-coded list.
    """
    tk = (type_key or "").lower()
    if "swim" in tk:
        return "swim_minutes"
    if "cycl" in tk or "bik" in tk or tk in ("virtual_ride", "bmx", "e_bike"):
        return "bike_minutes"
    if "run" in tk:
        return "run_minutes"
    return None


def _activity_local_date(act: dict) -> Optional[str]:
    """Extract the YYYY-MM-DD calendar date an activity belongs to.

    The live Connect API returns startTimeLocal as a string
    "YYYY-MM-DD HH:MM:SS" already in the device's wall-clock timezone, so we
    can take the date prefix directly. The GDPR-export shape uses a Unix epoch
    (ms) for the same field; reading that epoch as UTC reproduces the device
    local date (the same trick garmin_import.py relies on).
    """
    sl = act.get("startTimeLocal")
    if isinstance(sl, str) and len(sl) >= 10:
        return sl[:10]
    if isinstance(sl, (int, float)) and sl:
        ts = sl / 1000 if sl > 2e9 else sl
        return datetime.datetime.fromtimestamp(ts, tz=datetime.timezone.utc).date().isoformat()
    sg = act.get("startTimeGMT") or act.get("beginTimestamp")
    if isinstance(sg, str) and len(sg) >= 10:
        return sg[:10]
    if isinstance(sg, (int, float)) and sg:
        ts = sg / 1000 if sg > 2e9 else sg
        return datetime.datetime.fromtimestamp(ts, tz=datetime.timezone.utc).date().isoformat()
    return None


def _activity_start_time(act: dict) -> Optional[str]:
    """Extract "HH:MM:SS" from an activity's startTimeLocal (watch-local time).

    The live Connect API returns "YYYY-MM-DD HH:MM:SS" (hour sometimes single
    digit); fractional-second or timezone suffixes are tolerated. Used to
    place run/bike/swim activities on the app's daily schedule timeline at
    the time they actually happened.
    """
    sl = act.get("startTimeLocal")
    if not isinstance(sl, str) or " " not in sl:
        return None
    hms = sl.split(" ", 1)[1].split(".")[0].split("+")[0].strip()
    bits = hms.split(":")
    if len(bits) < 2:
        return None
    try:
        h, m = int(bits[0]), int(bits[1])
        s = int(bits[2]) if len(bits) > 2 else 0
    except ValueError:
        return None
    if not (0 <= h <= 23 and 0 <= m <= 59 and 0 <= s <= 59):
        return None
    return f"{h:02d}:{m:02d}:{s:02d}"


def fetch_activity_minutes(
    client: Garmin, start_date: str, end_date: str
) -> Tuple[Dict[str, Dict[str, int]], Dict[str, Dict[str, str]]]:
    """Fetch run/bike/swim durations for a date range, summed per day.

    Returns (minutes, start_times):
      minutes      {"run_minutes": {date: mins}, "bike_minutes": {...}, "swim_minutes": {...}}
      start_times  {"run_minutes": {date: "HH:MM:SS"}, ...} — watch-local start
                   time of the day's EARLIEST activity per category.
    Only days with at least one minute of a given sport are included, so a rest
    day simply has no entry (the linked habit is left untouched rather than
    being forced to a value).
    """
    seconds: Dict[str, Dict[str, float]] = {
        "run_minutes": {},
        "bike_minutes": {},
        "swim_minutes": {},
    }
    start_times: Dict[str, Dict[str, str]] = {
        "run_minutes": {},
        "bike_minutes": {},
        "swim_minutes": {},
    }
    try:
        activities = _safe(client.get_activities_by_date, start_date, end_date)
    except Exception as e:  # _safe already swallows, but be defensive
        logger.warning(f"Activity fetch failed for {start_date}..{end_date}: {e}")
        activities = None

    if isinstance(activities, list):
        for act in activities:
            if not isinstance(act, dict):
                continue
            duration = act.get("duration")
            if not duration or duration <= 0:
                continue
            date_str = _activity_local_date(act)
            if not date_str:
                continue
            atype = act.get("activityType") or {}
            cat = _categorise_activity(atype.get("typeKey", ""))
            if cat is None:
                continue
            seconds[cat][date_str] = seconds[cat].get(date_str, 0) + float(duration)
            t = _activity_start_time(act)
            if t:
                prev = start_times[cat].get(date_str)
                if prev is None or t < prev:
                    start_times[cat][date_str] = t

    # Convert accumulated seconds -> whole minutes (floor), drop zero-minute days.
    result: Dict[str, Dict[str, int]] = {}
    for cat, days in seconds.items():
        mins = {d: int(v // 60) for d, v in days.items() if v >= 60}
        if mins:
            result[cat] = mins
    logger.info(
        f"Activity minutes {start_date}..{end_date}: "
        f"run={len(result.get('run_minutes', {}))}d, "
        f"bike={len(result.get('bike_minutes', {}))}d, "
        f"swim={len(result.get('swim_minutes', {}))}d"
    )
    return result, start_times


# --------------------------------------------------------------------------- #
# Orchestration
# --------------------------------------------------------------------------- #
def fetch_garmin_data(days: int = DEFAULT_DAYS, force: bool = False) -> Dict[str, Any]:
    """
    Fetch Garmin data for the last `days` days and update the local cache.

    Args:
        days: Number of days to fetch (default: 7)
        force: Bypass rate limiting and force a fresh fetch

    Returns the cache dict. On token expiry, raises TokenExpiredError.
    """
    if not force and not can_fetch_now():
        logger.info("Skipping fetch due to rate limiting; returning existing cache.")
        return load_cache()

    # Warn (non-fatal) if the legacy per-run-login fetcher is still active.
    rogue_warnings = _check_for_rogue_processes()
    if rogue_warnings:
        logger.warning("=" * 60)
        logger.warning("WARNING: A legacy Garmin fetcher is still running!")
        logger.warning("It logs in on every metric fetch, which causes 429 IP")
        logger.warning("rate-limits that can block even token-based reads.")
        logger.warning("=" * 60)
        for w in rogue_warnings:
            logger.warning(f"  • {w}")
        logger.warning("Stop it, then wait ~30-60 min for the IP block to clear.")
        logger.warning("=" * 60)

    client = get_client()

    cache = load_cache()
    cache.setdefault("data", {})
    cache.setdefault("metadata", {})

    today = datetime.date.today()
    dates = [(today - datetime.timedelta(days=i)).isoformat() for i in range(days)]
    logger.info(f"Fetching {len(dates)} days: {dates}")

    for date_str in dates:
        metrics = fetch_daily_metrics(client, date_str)
        fitness_age = fetch_fitness_age(client, date_str)
        if fitness_age is not None:
            metrics["fitness_age"] = fitness_age
        # Merge so we never wipe a previously-captured value with a None.
        existing = cache["data"].get(date_str, {})
        for k, v in metrics.items():
            if v is not None or k not in existing:
                existing[k] = v
        cache["data"][date_str] = existing

    # --- Precise (one-decimal) VO2max via the GraphQL gateway ---
    # One call for the whole range (see fetch_vo2_precise). Stored under its
    # own cache key so the integer vo2_max stays untouched for consumers
    # that expect a whole number. The query reaches 30 days back so the
    # last-change row BEFORE the fetch window seeds the forward-fill below
    # (Garmin only emits rows when the value changes).
    lookback_start = (
        datetime.date.fromisoformat(dates[-1]) - datetime.timedelta(days=30)
    ).isoformat()
    vo2_precise = fetch_vo2_precise(client, lookback_start, dates[0])
    for date_str, value in vo2_precise.items():
        day = cache["data"].get(date_str)
        if day is not None:
            day["vo2_max_precise"] = value

    # Garmin's vo2MaxScalar only emits a row when the value CHANGES, so days
    # in between arrive without vo2_max_precise. Forward-fill each fetched
    # day with the latest known precise value (the context rows before the
    # window seed the carry) so consumers see a continuous series — the
    # same value Garmin Connect shows on those in-between days.
    carried: Optional[float] = None
    for date_str in sorted(set(list(vo2_precise.keys()) + dates)):
        v = vo2_precise.get(date_str)
        if v is not None:
            carried = float(v)
        if date_str in dates and carried is not None:
            day = cache["data"].get(date_str)
            if day is not None and day.get("vo2_max_precise") is None:
                day["vo2_max_precise"] = carried

    # --- Activity-type minutes (run / bike / swim) ---
    # Fetched once for the whole range (rate-limit friendly) and merged per day.
    # dates[-1] is the oldest day, dates[0] is today.
    activity_mins, activity_starts = fetch_activity_minutes(client, dates[-1], dates[0])
    for cat in ("run_minutes", "bike_minutes", "swim_minutes"):
        for date_str, mins in activity_mins.get(cat, {}).items():
            day = cache["data"].get(date_str)
            if day is not None:
                day[cat] = mins
        # Activity start times (watch-local) — the app uses them to place the
        # activity on its daily schedule timeline at the actual start time.
        tkey = cat.replace("_minutes", "_start_time")
        for date_str, t in activity_starts.get(cat, {}).items():
            day = cache["data"].get(date_str)
            if day is not None:
                day[tkey] = t

    cache["metadata"]["last_updated"] = datetime.datetime.now().isoformat()

    save_cache(cache)
    update_last_fetch_timestamp()
    logger.info("Data fetch completed successfully.")
    return cache


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Fetch Garmin health data")
    parser.add_argument("--days", type=int, default=DEFAULT_DAYS,
                        help=f"Number of days to fetch (default: {DEFAULT_DAYS})")
    parser.add_argument("--force", action="store_true",
                        help="Bypass rate limiting and force a fresh fetch")
    parser.add_argument("--backfill-spo2", nargs="*", metavar="YYYY-MM-DD",
                        help="Only (re)fetch the overnight SpO2 curve for the "
                             "given dates (default: last 7 days) and merge it "
                             "into the cache. No other metrics are touched and "
                             "the rate limiter is ignored (one sleep call/day).")
    parser.add_argument("--backfill-sleep", nargs="*", metavar="YYYY-MM-DD",
                        help="Only (re)fetch sleep stages + respiration + sleep "
                             "stress for the given dates (default: last 7 days) "
                             "and merge them into the cache. Existing values for "
                             "other metrics are not touched.")
    args = parser.parse_args()

    if args.backfill_sleep is not None:
        dates = args.backfill_sleep or [
            (datetime.date.today() - datetime.timedelta(days=i)).isoformat()
            for i in range(7)
        ]
        try:
            raise SystemExit(backfill_sleep(dates))
        except TokenExpiredError as e:
            logger.error(str(e))
            logger.error("Run: . venv/bin/activate && python3 auth_bridge.py")
            raise SystemExit(2)

    if args.backfill_spo2 is not None:
        dates = args.backfill_spo2 or [
            (datetime.date.today() - datetime.timedelta(days=i)).isoformat()
            for i in range(7)
        ]
        try:
            raise SystemExit(backfill_spo2(dates))
        except TokenExpiredError as e:
            logger.error(str(e))
            logger.error("Run: . venv/bin/activate && python3 auth_bridge.py")
            raise SystemExit(2)

    try:
        cache = fetch_garmin_data(days=args.days, force=args.force)
        print(f"\nCache contains data for {len(cache.get('data', {}))} days")
        print(f"Last updated: {cache.get('metadata', {}).get('last_updated', 'Unknown')}")
    except TokenExpiredError as e:
        # Explicit, actionable exit. auth_bridge.py is the ONLY thing that logs in.
        logger.error(str(e))
        logger.error("Run: . venv/bin/activate && python3 auth_bridge.py")
        raise SystemExit(2)
    except Exception as e:
        logger.error(f"Error: {e}")
        raise SystemExit(1)
