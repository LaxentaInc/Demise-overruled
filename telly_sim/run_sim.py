import json
import statistics
from pathlib import Path
from typing import Dict, List

from data_loader import load_all_archives
from policies import generate_candidate_pool, get_bad_counterexamples, run_policy_episode


PINGS_MS = [0, 100, 200, 300]
SIM_TICKS = 145  # ~7.25s continuous chain (35-55 blocks per run)


def run_full_sweep() -> dict:
    archive_data = load_all_archives()
    pool = generate_candidate_pool(rng_seed=2026)

    sweep_rows: List[dict] = []
    episodes_by_name: Dict[str, Dict[int, dict]] = {}

    for cfg in pool:
        ep_map: Dict[int, dict] = {}
        scores, blocks, ups, spds, uvs, max_rots = [], [], [], [], [], []
        falls = 0
        ghosts = 0
        for p_idx, ping in enumerate(PINGS_MS):
            ep = run_policy_episode(cfg, ping_ms=ping, max_ticks=SIM_TICKS, seed_offset=p_idx * 101)
            ep_map[ping] = ep
            s = ep["summary"]
            scores.append(s["score"])
            blocks.append(s["blocks"])
            ups.append(s["up_blocks"])
            spds.append(s["avg_speed"])
            uvs.append(s["uv_std"])
            max_rots.append(s["max_frame_deg_s"])
            falls += s["falls"]
            ghosts += s["ghosts"]

        episodes_by_name[cfg.name] = ep_map
        clean_4 = (falls == 0 and ghosts == 0 and min(ups) >= 2 and min(scores) > 150)
        sweep_rows.append({
            "name": cfg.name,
            "archetype": cfg.archetype,
            "tagline": cfg.tagline,
            "clean": clean_4,
            "avg_score": round(statistics.mean(scores), 1),
            "min_score": round(min(scores), 1),
            "falls": falls,
            "ghosts": ghosts,
            "avg_blocks": round(statistics.mean(blocks), 1),
            "avg_up": round(statistics.mean(ups), 1),
            "avg_up_ratio": round(sum(ups) / max(1, sum(blocks)), 3),
            "avg_mps": round(statistics.mean(spds) * 20.0, 2),
            "avg_uv_std": round(statistics.mean(uvs), 3),
            "peak_deg_s": round(max(max_rots), 0),
            "turn_speed": cfg.turn_speed_deg_s,
            "back_speed": cfg.back_speed_deg_s,
            "up_prob": cfg.up_step_prob,
            "delay": f"{cfg.out_delay_min_t}..{cfg.out_delay_max_t}",
        })

    sweep_rows.sort(key=lambda r: (1 if r["clean"] else 0, r["min_score"], r["avg_score"]), reverse=True)
    clean_rows = [r for r in sweep_rows if r["clean"]]

    # pick top 2 distinct aesthetic winners per archetype (so user picks visuals, not clones!)
    replays: List[dict] = []
    seen_arch_counts: Dict[str, int] = {}
    chosen_names: List[str] = []

    for row in clean_rows:
        arch = row["archetype"]
        cnt = seen_arch_counts.get(arch, 0)
        if cnt >= 2:
            continue
        seen_arch_counts[arch] = cnt + 1
        chosen_names.append(row["name"])
        for ping_pick in (0, 300):
            ep = episodes_by_name[row["name"]][ping_pick]
            ep_copy = json.loads(json.dumps(ep))
            ep_copy["group"] = "Top Aesthetic Finalists"
            rank_num = len(chosen_names)
            ep_copy["summary"]["name"] = f"#{rank_num} {arch} ({row['name']}) @ {ping_pick}ms"
            ep_copy["summary"]["rank"] = rank_num
            ep_copy["summary"]["clean_all_pings"] = True
            replays.append(ep_copy)

    # fallback if any archetype didn't have 2 clean ones
    if not clean_rows:
        for row in sweep_rows[:4]:
            ep = episodes_by_name[row["name"]][0]
            ep_copy = json.loads(json.dumps(ep))
            ep_copy["group"] = "Top Aesthetic Finalists"
            replays.append(ep_copy)

    # add counter-examples
    for bad_cfg in get_bad_counterexamples():
        ep = run_policy_episode(bad_cfg, ping_ms=0 if bad_cfg.name != "bad_blatant_snap" else 200, max_ticks=125)
        ep["group"] = "Why Bad Ones Fail"
        replays.append(ep)

    # add curated real recordings
    for rec in archive_data["recorded_replays"]:
        replays.append(rec)

    report = {
        "generated_by": "telly_sim/run_sim.py",
        "sessions": archive_data["sessions"],
        "active_cycles_count": archive_data["active_cycles_count"],
        "profile_summary": archive_data["profile_summary"],
        "sweep_summary": {
            "configs_tested": len(pool),
            "total_simulations": len(pool) * len(PINGS_MS),
            "pings_ms": PINGS_MS,
            "clean_zero_fall_zero_ghost": len(clean_rows),
            "top_winner_config": episodes_by_name[sweep_rows[0]["name"]][0]["config"],
            "archetype_leaders": chosen_names,
            "points": sweep_rows,
        },
        "replays": replays,
    }

    out_json = Path("telly_sim/sim_report.json")
    out_json.write_text(json.dumps(report), encoding="utf-8")
    print(f"Tested {len(pool)} configs x {len(PINGS_MS)} pings = {len(pool)*len(PINGS_MS)} runs")
    print(f"Clean (0 fall, 0 ghost across 0..300ms ping): {len(clean_rows)} / {len(pool)}")
    print("Top aesthetic finalists by archetype:")
    for n in chosen_names:
        r = next(x for x in sweep_rows if x["name"] == n)
        print(f"  {r['archetype']:16s} | {r['name']} | avgScore={r['avg_score']} min={r['min_score']} blk={r['avg_blocks']} up={r['avg_up']} ({int(r['avg_up_ratio']*100)}%) spd={r['avg_mps']}m/s peak={r['peak_deg_s']}deg/s")
    return report


if __name__ == "__main__":
    run_full_sweep()
