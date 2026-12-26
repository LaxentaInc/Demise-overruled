import json
import math
import statistics
from pathlib import Path
from typing import Any, Dict, List


ARCHIVE_FILES = [
    ("2204_swordrip_300ms", Path("run/demise/telly_archive/session_2026-12-26_2204_swordrip_300ms/telly_trace.jsonl")),
    ("blatant_human_smooth", Path("run/demise/telly_archive/session_2026-12-26_blatant_human_smooth/telly_trace.jsonl")),
]


def wrap180(deg: float) -> float:
    return ((deg + 180.0) % 360.0) - 180.0


def load_all_archives() -> Dict[str, Any]:
    # parses saved jsonl traces, ignores idle/lobby human cycles, extracts empirical stats & multi-cycle streaks
    all_cycles: List[dict] = []
    sessions_seen = []

    for label, path in ARCHIVE_FILES:
        if not path.exists():
            continue
        sessions_seen.append(label)
        cur_bridge_yaw = 0.0
        cur_cycles: Dict[int, dict] = {}
        with path.open("r", encoding="utf-8", errors="replace") as f:
            for line in f:
                line = line.strip()
                if not line:
                    continue
                try:
                    d = json.loads(line)
                except Exception:
                    continue
                ev = d.get("ev")
                if ev == "session":
                    cur_bridge_yaw = float(d.get("bridgeYaw", 0.0))
                elif ev == "cycle_start":
                    cyc = int(d["cyc"])
                    cur_cycles[cyc] = {
                        "session": label,
                        "cyc": cyc,
                        "prof": d.get("prof", "UNKNOWN"),
                        "bYaw": float(d.get("bYaw", cur_bridge_yaw)),
                        "start": d,
                        "ticks": [],
                        "pkts": [],
                        "end": None,
                    }
                elif ev in ("tick", "pkt", "cycle_end"):
                    cyc = d.get("cyc")
                    if cyc is None or cyc not in cur_cycles:
                        continue
                    if ev == "tick":
                        cur_cycles[cyc]["ticks"].append(d)
                    elif ev == "pkt":
                        cur_cycles[cyc]["pkts"].append(d)
                    elif ev == "cycle_end":
                        cur_cycles[cyc]["end"] = d

        for cyc in sorted(cur_cycles):
            c = cur_cycles[cyc]
            if not c["end"] or not c["ticks"]:
                continue
            prof = c["prof"]
            end = c["end"]
            blk = int(end.get("blk", 0))
            # ignore useless human walking in lobbies (zero blocks placed & small rotation)
            if prof == "HUMAN" and blk == 0 and abs(end.get("relYaw", [0, 0])[1] - end.get("relYaw", [0, 0])[0]) < 75.0:
                continue
            all_cycles.append(c)

    # compute profile summaries
    prof_summary: Dict[str, dict] = {}
    for prof in ("HUMAN", "SMOOTH", "BLATANT"):
        cs = [c for c in all_cycles if c["prof"] == prof]
        if not cs:
            continue
        ends = [c["end"] for c in cs]
        blks = [int(e.get("blk", 0)) for e in ends]
        ups = [int(e.get("upBlk", 0)) for e in ends]
        out_pks = [float(e.get("outPeak", 0.0)) for e in ends if e.get("outPeak", 0.0) > 0]
        back_pks = [float(e.get("backPeak", 0.0)) for e in ends if e.get("backPeak", 0.0) > 0]
        falls = sum(1 for e in ends if e.get("out") == "FELL")
        s08 = sum(int(e.get("s08", 0)) for e in ends)
        snk_cyc = sum(1 for c in cs if any(t.get("snk") == 1 for t in c["ticks"]))
        spds = [math.hypot(c["ticks"][0]["v"][0], c["ticks"][0]["v"][2]) for c in cs if c["ticks"]]
        tot_b = sum(blks)
        tot_u = sum(ups)
        prof_summary[prof] = {
            "cycles": len(cs),
            "falls": falls,
            "blocks": tot_b,
            "upBlocks": tot_u,
            "upRatio": round(tot_u / max(1, tot_b), 3),
            "maxChain": max(int(e.get("chain", 0)) for e in ends),
            "avgJumpSpd": round(statistics.mean(spds), 3) if spds else 0.0,
            "medOutPeak": round(statistics.median(out_pks), 1) if out_pks else 0.0,
            "maxOutPeak": round(max(out_pks), 1) if out_pks else 0.0,
            "medBackPeak": round(statistics.median(back_pks), 1) if back_pks else 0.0,
            "sneakCycles": snk_cyc,
            "s08Total": s08,
        }

    # extract clean multi-cycle recorded streaks so the viewer can replay real runs seamlessly
    recorded_clips = []
    for prof, min_blks, max_clips in (("HUMAN", 5, 3), ("BLATANT", 8, 2), ("SMOOTH", 6, 3)):
        streaks = _group_streaks(all_cycles, prof)
        for st in streaks[:max_clips]:
            clip = _streak_to_replay_clip(st)
            if clip and clip["summary"]["blocks"] >= min_blks:
                recorded_clips.append(clip)

    # also add notable recorded failure/ghost cycle if found
    for c in all_cycles:
        if c["prof"] == "SMOOTH" and (c["end"].get("out") == "FELL" or c["end"].get("ghost", 0) > 0):
            clip = _streak_to_replay_clip([c], tag_suffix="Recorded Fail/Ghost")
            if clip:
                recorded_clips.append(clip)
                break

    return {
        "sessions": sessions_seen,
        "active_cycles_count": len(all_cycles),
        "profile_summary": prof_summary,
        "recorded_replays": recorded_clips,
    }


def _group_streaks(all_cycles: List[dict], prof: str) -> List[List[dict]]:
    streaks: List[List[dict]] = []
    cur: List[dict] = []
    for c in all_cycles:
        if c["prof"] != prof:
            if cur:
                streaks.append(cur)
                cur = []
            continue
        e = c["end"]
        if cur and (c["session"] != cur[-1]["session"] or c["cyc"] != cur[-1]["cyc"] + 1):
            streaks.append(cur)
            cur = []
        if int(e.get("blk", 0)) > 0:
            cur.append(c)
        else:
            if cur:
                streaks.append(cur)
                cur = []
    if cur:
        streaks.append(cur)
    streaks.sort(key=lambda s: (sum(x["end"].get("blk", 0) for x in s), len(s)), reverse=True)
    return streaks


def _streak_to_replay_clip(streak: List[dict], tag_suffix: str = "") -> dict:
    # converts consecutive real recorded cycles into normalized local coordinates (+Z forward) for the viewer
    ticks = []
    seen_t = set()
    for c in streak:
        for t in c["ticks"]:
            tk = int(t["tick"])
            if tk in seen_t:
                continue
            seen_t.add(tk)
            ticks.append((c, t))
    if len(ticks) < 4:
        return None

    c0, t0 = ticks[0]
    b_yaw = float(c0["bYaw"])
    rad = math.radians(-b_yaw)
    cos_r, sin_r = math.cos(rad), math.sin(rad)

    def to_local(wx: float, wy: float, wz: float) -> List[float]:
        dx = wx - float(t0["pos"][0])
        dz = wz - float(t0["pos"][2])
        lx = dx * cos_r - dz * sin_r + 0.5
        lz = dx * sin_r + dz * cos_r + 0.5
        return [round(lx, 4), round(wy - float(math.floor(t0["pos"][1])) + 70.0, 4), round(lz, 4)]

    # map C08 placements by tick
    c08_by_tick: Dict[int, List[dict]] = {}
    for c in streak:
        for pk in c["pkts"]:
            if pk.get("k") == "C08" and pk.get("face") not in (None, 255):
                c08_by_tick.setdefault(int(pk["tick"]), []).append(pk)

    frames = []
    prev_yaw = None
    prev_placed_y = 69
    blocks_total = 0
    up_blocks = 0
    uv_x, uv_y = [], []
    sneak_ticks = 0
    ghosts = sum(int(c["end"].get("ghost", 0)) for c in streak)
    fell = any(c["end"].get("out") == "FELL" for c in streak)
    ping_ms = int(streak[0]["end"].get("pingMs", -1))

    for i, (c, t) in enumerate(ticks):
        lpos = to_local(*t["pos"])
        vx, vy, vz = t["v"]
        lvx = vx * cos_r - vz * sin_r
        lvz = vx * sin_r + vz * cos_r
        ryaw = wrap180(float(t["rot"][0]) - b_yaw)
        rpit = float(t["rot"][1])
        dyaw = 0.0 if prev_yaw is None else wrap180(ryaw - prev_yaw)
        prev_yaw = ryaw
        spd = math.hypot(vx, vz)
        if t.get("snk") == 1:
            sneak_ticks += 1

        placed_obj = None
        ray = t.get("ray")
        ray_out = None
        if ray and ray.get("t") == "BLK" and "h" in ray:
            hp = to_local(*ray["h"])
            rp = ray["p"]
            r_local_b = to_local(rp[0] + 0.5, rp[1], rp[2] + 0.5)
            ray_out = {
                "hit": hp,
                "p": [math.floor(r_local_b[0]), round(r_local_b[1]), math.floor(r_local_b[2])],
                "f": ray.get("f", "south"),
                "d": round(float(ray.get("d", 0.0)), 2),
                "uv": [round(float(x), 3) for x in ray.get("uv", [0.5, 0.5])],
            }
            if int(t["tick"]) in c08_by_tick:
                # approximate newly placed block voxel from hit pos + face normal
                nx, ny, nz = {"north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0), "up": (0, 1, 0), "down": (0, -1, 0)}.get(ray_out["f"], (0, 0, 1))
                # rotate normal into local frame
                lnx = round(nx * cos_r - nz * sin_r)
                lnz = round(nx * sin_r + nz * cos_r)
                pb = [ray_out["p"][0] + lnx, ray_out["p"][1] + ny, ray_out["p"][2] + lnz]
                is_up = (pb[1] > prev_placed_y) or (ray_out["f"] == "up")
                prev_placed_y = max(prev_placed_y, pb[1])
                blocks_total += 1
                if is_up:
                    up_blocks += 1
                uv_x.append(ray_out["uv"][0])
                uv_y.append(ray_out["uv"][1])
                placed_obj = {
                    "b": pb,
                    "face": ray_out["f"],
                    "uv": ray_out["uv"],
                    "dist": ray_out["d"],
                    "up": is_up,
                }

        keys_str = str(t.get("keys", ""))
        tin = t.get("in", [0, 0, 0, 0])
        frames.append({
            "t": i,
            "pos": lpos,
            "v": [round(lvx, 4), round(vy, 4), round(lvz, 4)],
            "spd": round(spd, 4),
            "rot": [round(ryaw, 2), round(rpit, 2)],
            "dYaw": round(dyaw, 2),
            "gnd": int(t.get("gnd", 0)),
            "spr": int(t.get("spr", 0)),
            "snk": int(t.get("snk", 0)),
            "in": [1 if "W" in keys_str else (-1 if "S" in keys_str else 0), 1 if "A" in keys_str else (-1 if "D" in keys_str else 0), 1 if "J" in keys_str else 0],
            "phase": "PLACE" if placed_obj else ("LAND" if t.get("gnd") == 1 else "AIR"),
            "ray": ray_out,
            "placed": placed_obj,
            "ghost": None,
        })

    prof = streak[0]["prof"]
    c_start, c_end = streak[0]["cyc"], streak[-1]["cyc"]
    avg_spd = statistics.mean([f["spd"] for f in frames])
    pitches = [f["rot"][1] for f in frames if f["gnd"] == 0]
    uv_std = statistics.pstdev(uv_x + uv_y) if len(uv_x + uv_y) > 1 else 0.0
    max_dy = max((abs(f["dYaw"]) for f in frames), default=0.0)
    up_ratio = up_blocks / max(1, blocks_total)
    title = f"Recorded {prof} #{c_start}..{c_end}" if len(streak) > 1 else f"Recorded {prof} #{c_start}"
    if tag_suffix:
        title += f" ({tag_suffix})"

    return {
        "group": "Real Recordings",
        "archetype": prof,
        "summary": {
            "id": f"rec_{prof}_{c_start}_{c_end}",
            "name": title,
            "tagline": f"{len(streak)} jumps | {blocks_total} blk | {up_blocks} climb | {round(avg_spd*20, 2)} m/s",
            "style_badge": prof,
            "blocks": blocks_total,
            "up_blocks": up_blocks,
            "up_ratio": round(up_ratio, 3),
            "falls": 1 if fell else 0,
            "fell": fell,
            "ghosts": ghosts,
            "sneak_ticks": sneak_ticks,
            "avg_speed": round(avg_spd, 4),
            "speed_mps": round(avg_spd * 20.0, 2),
            "max_tick_yaw": round(max_dy, 1),
            "max_frame_deg_s": round(max((float(c["end"].get("outPeak", 0.0)) for c in streak), default=0.0), 0),
            "uv_std": round(uv_std, 3),
            "pitch_std": round(statistics.pstdev(pitches), 1) if len(pitches) > 1 else 0.0,
            "ping_ms": ping_ms,
            "score": round(100 + blocks_total * 4 + up_blocks * 6 - (180 if fell else 0) - ghosts * 90 - sneak_ticks * 4, 1),
            "penalties": [],
            "source": f"{streak[0]['session']} ({len(streak)} cycles)",
        },
        "config": None,
        "frames": frames,
    }
