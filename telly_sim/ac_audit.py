import statistics
from typing import Dict, List


def audit_simulation_run(
    frames: List[dict],
    placements: List[dict],
    frame_peaks_deg_s: List[float],
    turn_delays_ticks: List[int],
    land_pauses_ticks: List[int],
    cycle_jump_speeds: List[float],
    reach_misses: int,
    ghost_reverts: int,
    fell: bool,
    wrap360_count: int,
) -> Dict:
    # scores a multi-cycle telly simulation on survival, ac safety (vulcan heuristics), & human aesthetics
    penalties = []
    score = 0.0

    blocks = len(placements)
    up_blocks = sum(1 for p in placements if p["up"])
    up_ratio = up_blocks / max(1, blocks)
    sneak_ticks = sum(1 for f in frames if f["snk"] == 1)
    speeds = [f["spd"] for f in frames]
    avg_spd = statistics.mean(speeds) if speeds else 0.0
    max_tick_dyaw = max((abs(f["dYaw"]) for f in frames), default=0.0)
    max_frame_deg_s = max(frame_peaks_deg_s, default=0.0)

    uvs = [p["uv"][0] for p in placements] + [p["uv"][1] for p in placements]
    uv_std = statistics.pstdev(uvs) if len(uvs) > 1 else 0.0
    air_pitches = [f["rot"][1] for f in frames if f["gnd"] == 0]
    pitch_std = statistics.pstdev(air_pitches) if len(air_pitches) > 1 else 0.0

    # detect ugly head jitter: rapid direction reversals in pitch (>2.5 deg) or yaw (>3.5 deg) during air/turn
    pitch_revs = 0
    yaw_revs = 0
    for i in range(2, len(frames)):
        f0, f1, f2 = frames[i - 2], frames[i - 1], frames[i]
        if f1["gnd"] == 0 and f2["gnd"] == 0 and f1["phase"] in ("TURN", "PLACE") and f2["phase"] in ("TURN", "PLACE"):
            dp1 = f1["rot"][1] - f0["rot"][1]
            dp2 = f2["rot"][1] - f1["rot"][1]
            if dp1 * dp2 < 0 and abs(dp1) > 2.2 and abs(dp2) > 2.2:
                pitch_revs += 1
            dy1 = f1["dYaw"]
            dy2 = f2["dYaw"]
            if dy1 * dy2 < 0 and abs(dy1) > 3.5 and abs(dy2) > 3.5:
                yaw_revs += 1
    head_jitter_events = pitch_revs + yaw_revs

    # rewards: chain blocks, balanced natural stairwave climb, sprint speed, smooth flow, natural uv spread
    score += blocks * 6.0
    if 0.16 <= up_ratio <= 0.55:
        score += 55.0 + min(up_blocks, 16) * 2.5
    elif up_blocks > 0:
        score += up_blocks * 2.0

    score += max(0.0, (avg_spd - 0.17) * 520.0)
    score += min(45.0, uv_std * 190.0)
    score += min(25.0, pitch_std * 1.4)

    # hard & heuristic penalties matching vulcan / server anticheat + aesthetics requirements
    if fell:
        penalties.append({"code": "FALL", "pts": -280, "msg": "Player fell off the bridge."})
        score -= 280.0

    if ghost_reverts > 0:
        pts = -130 * ghost_reverts
        penalties.append({"code": "GHOST_REVERT", "pts": pts, "msg": f"{ghost_reverts} S23/S08 ghost block revert(s) under latency."})
        score += pts

    if sneak_ticks > 0:
        pts = -140 - sneak_ticks * 3
        penalties.append({"code": "SNEAK_STALL", "pts": pts, "msg": f"Sneaked for {sneak_ticks} ticks (kills momentum + flagged pattern)."})
        score += pts

    if blocks >= 6 and (up_blocks == 0 or up_ratio < 0.09):
        penalties.append({"code": "FLAT_MACRO", "pts": -190, "msg": f"Flat horizontal bridge ({up_blocks}/{blocks} climb) looks automated."})
        score -= 190.0
    elif blocks >= 10 and up_ratio > 0.72:
        penalties.append({"code": "MONOTONIC_STAIRS", "pts": -80, "msg": "Too steep monotonic staircasing without natural wave."})
        score -= 80.0

    if max_frame_deg_s > 2400.0 or max_tick_dyaw > 74.0:
        penalties.append({
            "code": "VULCAN_ROT_SPIKE",
            "pts": -150,
            "msg": f"Frame snap {round(max_frame_deg_s)} deg/s or {round(max_tick_dyaw,1)} deg/tick risks Vulcan rotation check.",
        })
        score -= 150.0
    elif max_frame_deg_s > 1950.0:
        penalties.append({
            "code": "BRISK_FLICK",
            "pts": -25,
            "msg": f"Slightly brisk flick peak ({round(max_frame_deg_s)} deg/s).",
        })
        score -= 25.0

    if wrap360_count > 0:
        penalties.append({"code": "WRAP360_SPIN", "pts": -160, "msg": f"{wrap360_count} full 360 spin(s) instead of clean out-and-back unwind."})
        score -= 160.0

    if blocks >= 4 and uv_std < 0.06:
        penalties.append({"code": "LOW_UV_VAR", "pts": -110, "msg": f"Pixel-perfect face aim (UV std {uv_std:.3f})."})
        score -= 110.0

    if len(air_pitches) >= 12 and pitch_std < 4.5:
        penalties.append({"code": "PITCH_FLATLINE", "pts": -95, "msg": f"Pitch flatline (std {pitch_std:.1f} deg)."})
        score -= 95.0

    if head_jitter_events > 2:
        pts = -min(260, head_jitter_events * 28)
        penalties.append({"code": "HEAD_JITTER", "pts": pts, "msg": f"{head_jitter_events} camera jitter reversals ({pitch_revs} pitch, {yaw_revs} yaw)."})
        score += pts

    # check for constant-period macro signatures across cycles
    if len(land_pauses_ticks) >= 4 and statistics.pstdev(land_pauses_ticks) == 0.0 and len(turn_delays_ticks) >= 4 and statistics.pstdev(turn_delays_ticks) == 0.0:
        penalties.append({"code": "CONSTANT_TIMING", "pts": -90, "msg": "Identical turn delay & landing ticks every jump."})
        score -= 90.0

    if avg_spd < 0.165 and not fell:
        penalties.append({"code": "LOW_MOMENTUM", "pts": -75, "msg": f"Slow average speed ({avg_spd*20:.2f} m/s)."})
        score -= 75.0

    if reach_misses > 2:
        pts = -min(40, reach_misses * 4)
        penalties.append({"code": "EDGE_MISSES", "pts": pts, "msg": f"{reach_misses} placement frames exceeded safe reach."})
        score += pts

    # compute easy visual grades for oliver
    flow_score = 100.0
    if max_frame_deg_s > 2000:
        flow_score -= 35
    if wrap360_count > 0:
        flow_score -= 40
    if sneak_ticks > 0:
        flow_score -= 30
    if len(cycle_jump_speeds) > 2 and min(cycle_jump_speeds) < 0.15:
        flow_score -= 20

    return {
        "blocks": blocks,
        "up_blocks": up_blocks,
        "up_ratio": round(up_ratio, 3),
        "fell": fell,
        "falls": 1 if fell else 0,
        "ghosts": ghost_reverts,
        "sneak_ticks": sneak_ticks,
        "avg_speed": round(avg_spd, 4),
        "speed_mps": round(avg_spd * 20.0, 2),
        "max_tick_yaw": round(max_tick_dyaw, 1),
        "max_frame_deg_s": round(max_frame_deg_s, 0),
        "uv_std": round(uv_std, 3),
        "pitch_std": round(pitch_std, 1),
        "jitter_events": head_jitter_events,
        "flow_score": round(max(0.0, flow_score), 0),
        "score": round(score, 1),
        "penalties": penalties,
    }
