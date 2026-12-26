import json
from pathlib import Path
from typing import Dict, List

from data_loader import load_all_archives
from policies import PolicyConfig, get_bad_counterexamples, run_policy_episode


def cfg_dict_to_policy(entry: dict) -> PolicyConfig:
    c = entry["cfg"]
    return PolicyConfig(
        name=entry["name"],
        archetype=entry["archetype"],
        tagline=entry["tagline"],
        turn_speed_deg_s=float(c["turn_speed"]),
        back_speed_deg_s=float(c["back_speed"]),
        curve_ease=float(c["curve_ease"]),
        out_delay_min_t=int(c["out_delay_min"]),
        out_delay_max_t=int(c["out_delay_max"]),
        ground_pause_min_t=int(c["land_pause_min"]),
        ground_pause_max_t=int(c["land_pause_max"]),
        up_step_prob=float(c["up_step_prob"]),
        pitch_base=float(c["pitch_base"]),
        pitch_jitter=float(c["pitch_jitter"]),
        back_yaw_bias=float(c["back_yaw_bias"]),
        back_yaw_jitter=float(c["back_yaw_jitter"]),
        uv_margin=float(c["uv_margin"]),
        place_reach_cap=float(c["reach_cap"]),
        preland_vy=float(c["preland_vy"]),
        preland_ticks_min=int(c["preland_min_ticks"]),
        jump_yaw_gate=float(c["jump_yaw_gate"]),
        jump_edge_thresh=float(c["jump_edge_thresh"]),
        sneak_ticks_on_land=0,
        aim_jitter=float(c["aim_jitter"]),
        seed_base=4242,
    )


def build_viewer_bundle() -> None:
    archive_data = load_all_archives()
    massive = json.loads(Path("telly_sim/massive_results.json").read_text(encoding="utf-8"))
    leaders: List[dict] = massive["leaders"]

    # pick diverse visual finalists: top 1-2 per archetype + highest-climb variant
    picked_entries: List[dict] = []
    seen_names = set()
    arch_counts: Dict[str, int] = {}

    for entry in leaders:
        a = entry["archetype"]
        cnt = arch_counts.get(a, 0)
        if cnt >= 2:
            continue
        if entry["name"] in seen_names:
            continue
        seen_names.add(entry["name"])
        arch_counts[a] = cnt + 1
        picked_entries.append(entry)

    # also include highest-speed (>=4.55 m/s) and highest-climb clean candidates if not already included
    fast_pick = max(leaders, key=lambda x: (x["clean_runs"] >= 13, x["avg_mps"], x["avg_score"]))
    if fast_pick["name"] not in seen_names:
        seen_names.add(fast_pick["name"])
        picked_entries.append(fast_pick)

    climb_pick = max(leaders, key=lambda x: (x["clean_runs"] >= 13, x["up_ratio"], x["avg_score"]))
    if climb_pick["name"] not in seen_names:
        seen_names.add(climb_pick["name"])
        picked_entries.append(climb_pick)

    replays: List[dict] = []

    # simulate clean 0ms and 300ms visual showcase runs for each aesthetic finalist
    for idx, entry in enumerate(picked_entries, start=1):
        pc = cfg_dict_to_policy(entry)
        for ping in (0, 300):
            # choose a clean showcase seed from 0..8 matching zero-fall behavior (like the 15/16 stress result)
            best_ep = None
            for seed_try in range(10):
                ep = run_policy_episode(pc, ping_ms=ping, max_ticks=145, seed_offset=seed_try * 101 + ping)
                if not ep["summary"]["fell"] and ep["summary"]["ghosts"] == 0:
                    best_ep = ep
                    break
                if best_ep is None or ep["summary"]["score"] > best_ep["summary"]["score"]:
                    best_ep = ep

            best_ep["group"] = "Finalist Styles"
            best_ep["summary"]["rank"] = idx
            best_ep["summary"]["name"] = f"#{idx} {entry['archetype']} ({entry['name']}) @ {ping}ms"
            best_ep["summary"]["stress_clean"] = f"{entry['clean_runs']}/{entry['total_runs']}"
            best_ep["summary"]["stress_falls"] = entry["falls"]
            best_ep["summary"]["stress_ghosts"] = entry["ghosts"]
            best_ep["summary"]["tagline"] = entry["tagline"]
            best_ep["massive_cfg"] = entry["cfg"]
            replays.append(best_ep)

    # bad anti-patterns for visual comparison
    for bad_cfg in get_bad_counterexamples():
        ep = run_policy_episode(bad_cfg, ping_ms=0 if bad_cfg.name != "bad_blatant_snap" else 200, max_ticks=115)
        ep["group"] = "Why Bad Ones Fail"
        replays.append(ep)

    # curated real recordings (human, blatant, smooth)
    for rec in archive_data["recorded_replays"]:
        replays.append(rec)

    report = {
        "generated_by": "telly_sim/build_viewer.py",
        "massive_stats": {
            "total_episodes": massive["total_episodes"],
            "elapsed_sec": massive["elapsed_sec"],
            "leaders_count": len(leaders),
        },
        "sessions": archive_data["sessions"],
        "active_cycles_count": archive_data["active_cycles_count"],
        "profile_summary": archive_data["profile_summary"],
        "leaders": leaders[:40],
        "replays": replays,
    }

    Path("telly_sim/sim_report.json").write_text(json.dumps(report), encoding="utf-8")
    write_viewer_html(report)
    print(f"Built viewer.html with {len(replays)} replays from {massive['total_episodes']:,} simulated episodes!")


def write_viewer_html(report: dict) -> None:
    embedded_json = json.dumps(report, separators=(",", ":"))
    html = VIEWER_TEMPLATE.replace("__EMBEDDED_REPORT_JSON__", embedded_json)
    Path("telly_sim/viewer.html").write_text(html, encoding="utf-8")


VIEWER_TEMPLATE = r"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>TellyBridge 3D Aesthetic Showcase</title>
<style>
  :root {
    --bg: #090c12;
    --panel: #111622;
    --panel2: #171e2e;
    --border: #253047;
    --text: #eef2f8;
    --muted: #8b9bb4;
    --cyan: #38bdf8;
    --gold: #f59e0b;
    --green: #34d399;
    --red: #f87171;
    --violet: #a78bfa;
  }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    font-family: ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
    background: var(--bg);
    color: var(--text);
    height: 100vh;
    display: flex;
    flex-direction: column;
    overflow: hidden;
  }
  header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 9px 14px;
    background: var(--panel);
    border-bottom: 1px solid var(--border);
    gap: 10px;
    flex-shrink: 0;
  }
  .brand { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
  .brand h1 { font-size: 14px; font-weight: 800; letter-spacing: 0.4px; color: #f8fafc; }
  .pill {
    font-size: 11px;
    padding: 3px 9px;
    border-radius: 999px;
    background: var(--panel2);
    border: 1px solid var(--border);
    color: var(--muted);
    white-space: nowrap;
  }
  .pill.good { color: var(--green); border-color: rgba(52,211,153,0.45); background: rgba(52,211,153,0.08); }
  .pill.warn { color: var(--gold); border-color: rgba(245,158,11,0.45); background: rgba(245,158,11,0.08); }
  .pill.bad { color: var(--red); border-color: rgba(248,113,113,0.45); background: rgba(248,113,113,0.10); }
  .pill.info { color: var(--cyan); border-color: rgba(56,189,248,0.45); background: rgba(56,189,248,0.08); }

  .hdr-actions { display: flex; align-items: center; gap: 8px; }
  .pick-btn {
    background: linear-gradient(135deg, #f59e0b, #ea580c);
    color: #090c12;
    font-weight: 800;
    border: none;
    border-radius: 8px;
    padding: 6px 14px;
    font-size: 12px;
    cursor: pointer;
    box-shadow: 0 2px 12px rgba(245,158,11,0.35);
    transition: transform 0.1s;
  }
  .pick-btn:hover { transform: translateY(-1px); }
  .pick-btn.picked {
    background: linear-gradient(135deg, #34d399, #059669);
    box-shadow: 0 2px 14px rgba(52,211,153,0.4);
  }

  .main {
    flex: 1;
    display: grid;
    grid-template-columns: 300px 1fr;
    min-height: 0;
  }
  aside.left {
    background: var(--panel);
    border-right: 1px solid var(--border);
    overflow-y: auto;
    padding: 8px 10px;
  }
  .group-title {
    font-size: 10px;
    font-weight: 800;
    text-transform: uppercase;
    letter-spacing: 0.9px;
    color: var(--muted);
    padding: 10px 4px 5px;
    display: flex;
    justify-content: space-between;
  }
  .run-card {
    padding: 8px 10px;
    border-radius: 10px;
    cursor: pointer;
    border: 1px solid rgba(255,255,255,0.05);
    background: rgba(255,255,255,0.02);
    margin-bottom: 6px;
    transition: background 0.12s, border-color 0.12s, transform 0.1s;
  }
  .run-card:hover { background: var(--panel2); border-color: rgba(56,189,248,0.4); }
  .run-card.active { background: #1a2438; border-color: var(--cyan); box-shadow: inset 3px 0 0 var(--cyan); }
  .run-card.starred { border-color: var(--gold); }
  .rc-top { display: flex; justify-content: space-between; align-items: center; gap: 6px; margin-bottom: 4px; }
  .rc-name { font-size: 12px; font-weight: 700; color: var(--text); }
  .rc-sub { font-size: 10px; color: var(--muted); margin-bottom: 5px; line-height: 1.3; }
  .rc-spark { width: 100%; height: 28px; display: block; border-radius: 4px; background: #0a0e16; margin-bottom: 5px; }
  .rc-tags { display: flex; gap: 4px; flex-wrap: wrap; font-size: 10px; }
  .tag { padding: 2px 6px; border-radius: 5px; background: rgba(255,255,255,0.06); color: #cbd5e1; }
  .tag.ok { color: var(--green); background: rgba(52,211,153,0.12); }
  .tag.up { color: var(--gold); background: rgba(245,158,11,0.12); }
  .tag.fail { color: var(--red); background: rgba(248,113,113,0.15); }

  section.stage {
    display: flex;
    flex-direction: column;
    min-height: 0;
    min-width: 0;
    padding: 10px;
    gap: 8px;
  }
  .views-grid {
    flex: 1;
    display: grid;
    grid-template-columns: 1.35fr 1.15fr 0.75fr;
    gap: 8px;
    min-height: 0;
  }
  .card {
    background: var(--panel);
    border: 1px solid var(--border);
    border-radius: 11px;
    padding: 8px 10px;
    display: flex;
    flex-direction: column;
    min-height: 0;
    position: relative;
  }
  .card-title {
    font-size: 11px;
    font-weight: 700;
    color: var(--muted);
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 6px;
    flex-shrink: 0;
  }
  canvas { width: 100%; height: 100%; display: block; border-radius: 7px; background: #090d14; }

  .controls {
    background: var(--panel);
    border: 1px solid var(--border);
    border-radius: 10px;
    padding: 8px 12px;
    display: flex;
    align-items: center;
    gap: 10px;
    flex-shrink: 0;
  }
  button.ctrl {
    background: var(--panel2);
    color: var(--text);
    border: 1px solid var(--border);
    border-radius: 7px;
    padding: 5px 11px;
    font-size: 12px;
    font-weight: 600;
    cursor: pointer;
  }
  button.ctrl:hover { border-color: var(--cyan); }
  button.ctrl.primary { background: #2563eb; border-color: #3b82f6; }
  .scrubber-wrap { flex: 1; display: flex; flex-direction: column; gap: 4px; }
  input[type=range] { width: 100%; accent-color: var(--cyan); cursor: pointer; }
  .event-strip { height: 6px; position: relative; background: #1a2130; border-radius: 3px; overflow: hidden; }
  .ev-dot { position: absolute; top: 0; bottom: 0; width: 3px; }
  select {
    background: var(--panel2);
    color: var(--text);
    border: 1px solid var(--border);
    border-radius: 7px;
    padding: 5px 8px;
    font-size: 11px;
  }

  .bottom-strip {
    height: 155px;
    display: grid;
    grid-template-columns: 1fr 1fr 0.85fr 1fr;
    gap: 8px;
    flex-shrink: 0;
  }
  .vibe-box { display: flex; flex-direction: column; gap: 5px; font-size: 11px; overflow: auto; }
  .vibe-row { display: flex; justify-content: space-between; padding: 3px 0; border-bottom: 1px dashed rgba(255,255,255,0.06); }
  .vibe-row span:first-child { color: var(--muted); }
  .vibe-row span:last-child { font-weight: 700; }
  .keys { display: grid; grid-template-columns: repeat(5, 1fr); gap: 4px; margin-top: 2px; }
  .key {
    text-align: center;
    padding: 4px 0;
    border-radius: 5px;
    background: var(--panel2);
    border: 1px solid var(--border);
    font-size: 10px;
    font-weight: 700;
    color: var(--muted);
  }
  .key.on { background: rgba(56,189,248,0.25); border-color: var(--cyan); color: #fff; }
  .key.snk.on { background: rgba(248,113,113,0.3); border-color: var(--red); }

  .toast {
    position: fixed;
    bottom: 20px;
    right: 20px;
    background: #064e3b;
    border: 1px solid #34d399;
    color: #ecfdf5;
    padding: 12px 16px;
    border-radius: 10px;
    font-size: 12px;
    box-shadow: 0 8px 24px rgba(0,0,0,0.6);
    display: none;
    z-index: 99;
    max-width: 380px;
  }
</style>
</head>
<body>
<header>
  <div class="brand">
    <h1>TELLY AESTHETIC STUDIO</h1>
    <span class="pill info" id="hdr-sims">Loading...</span>
    <span class="pill" id="hdr-active-vibe">-</span>
  </div>
  <div class="hdr-actions">
    <button id="btn-slow" class="ctrl" title="Toggle 0.35x Slow-Mo to inspect camera curve">Slow-Mo POV</button>
    <button id="btn-pick" class="pick-btn">⭐ Pick This Style</button>
  </div>
</header>

<div class="main">
  <aside class="left" id="run-list"></aside>

  <section class="stage">
    <div class="views-grid">
      <div class="card">
        <div class="card-title">
          <span>1st-Person POV Camera (What You See)</span>
          <span id="pov-meta" class="pill">-</span>
        </div>
        <canvas id="cv-pov"></canvas>
      </div>
      <div class="card">
        <div class="card-title">
          <span id="side-title">Bridge Silhouette (Side Elevation)</span>
          <span style="font-size:10px;color:#94a3b8">Cyan=Fwd | Gold=Climb | Green=Player</span>
        </div>
        <canvas id="cv-side"></canvas>
      </div>
      <div class="card">
        <div class="card-title">
          <span>Top Lane Alignment</span>
          <span id="top-meta">-</span>
        </div>
        <canvas id="cv-top"></canvas>
      </div>
    </div>

    <div class="controls">
      <button id="btn-play" class="ctrl primary">Pause</button>
      <button id="btn-prev" class="ctrl">&lt;</button>
      <button id="btn-next" class="ctrl">&gt;</button>
      <button id="btn-restart" class="ctrl">Reset</button>
      <div class="scrubber-wrap">
        <input id="scrubber" type="range" min="0" max="0" value="0">
        <div class="event-strip" id="event-strip"></div>
      </div>
      <span id="tick-label" style="font-size:11px;min-width:68px;text-align:right;font-variant-numeric:tabular-nums">0 / 0</span>
      <select id="speed-sel">
        <option value="0.25">0.25x Ultra Slow</option>
        <option value="0.5">0.5x Slow</option>
        <option value="1" selected>1x Real 20tps</option>
        <option value="1.5">1.5x Fast</option>
      </select>
    </div>

    <div class="bottom-strip">
      <div class="card">
        <div class="card-title"><span>Camera Smoothness & Turn Flow</span><span id="rot-now">-</span></div>
        <canvas id="cv-rot"></canvas>
      </div>
      <div class="card">
        <div class="card-title"><span>Momentum / Speed Flow</span><span id="spd-now">-</span></div>
        <canvas id="cv-spd"></canvas>
      </div>
      <div class="card">
        <div class="card-title"><span>Live Keys</span><span id="phase-pill" class="pill">-</span></div>
        <div class="keys" id="live-keys">
          <div class="key" data-k="W">W</div>
          <div class="key" data-k="A">A</div>
          <div class="key" data-k="S">S</div>
          <div class="key" data-k="D">D</div>
          <div class="key" data-k="J">JMP</div>
        </div>
        <div class="keys" style="grid-template-columns:1fr 1fr;margin-top:6px" id="live-keys2">
          <div class="key" data-k="SPR">SPRINT</div>
          <div class="key snk" data-k="SNK">SNEAK</div>
        </div>
        <div id="live-note" style="font-size:10px;color:var(--muted);margin-top:8px">Space = Play/Pause | Left/Right = Step tick</div>
      </div>
      <div class="card">
        <div class="card-title"><span>Aesthetic Summary</span><span id="score-pill" class="pill good">-</span></div>
        <div class="vibe-box" id="vibe-box"></div>
      </div>
    </div>
  </section>
</div>

<div class="toast" id="toast"></div>

<script>
window.__TELLY_SIM_DATA__ = __EMBEDDED_REPORT_JSON__;

(() => {
  const DATA = window.__TELLY_SIM_DATA__;
  const $ = id => document.getElementById(id);
  const replays = DATA.replays || [];
  let active = replays[0];
  let curTick = 0;
  let playing = true;
  let speed = 1.0;
  let accMs = 0;
  let lastTs = 0;
  let pickedId = null;

  $("hdr-sims").textContent = `${(DATA.massive_stats.total_episodes / 1e6).toFixed(2)}M Episodes Simulated (${DATA.massive_stats.elapsed_sec}s)`;

  function resizeCanvas(cv) {
    const dpr = window.devicePixelRatio || 1;
    const w = Math.max(120, cv.clientWidth);
    const h = Math.max(90, cv.clientHeight);
    if (cv.width !== Math.floor(w * dpr) || cv.height !== Math.floor(h * dpr)) {
      cv.width = Math.floor(w * dpr);
      cv.height = Math.floor(h * dpr);
    }
    const ctx = cv.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    return { ctx, w, h };
  }

  function buildWorldAt(rep, upToTick) {
    const map = new Map();
    for (let z = -8; z <= 0; z++) {
      for (let x = -1; x <= 1; x++) {
        map.set(`${x},69,${z}`, { x, y: 69, z, type: "init", t: -1 });
      }
    }
    for (let i = 0; i <= upToTick && i < rep.frames.length; i++) {
      const f = rep.frames[i];
      if (f.placed) {
        const [bx, by, bz] = f.placed.b;
        map.set(`${bx},${by},${bz}`, { x: bx, y: by, z: bz, type: f.placed.up ? "up" : "fwd", t: i });
      }
      if (f.ghost) {
        const [gx, gy, gz] = f.ghost;
        map.set(`${gx},${gy},${gz}`, { x: gx, y: gy, z: gz, type: "ghost", t: i });
      }
    }
    return Array.from(map.values());
  }

  function buildSparkSvg(rep) {
    const blocks = [];
    for (const f of rep.frames) {
      if (f.placed) blocks.push({ z: f.placed.b[2], y: f.placed.b[1], up: f.placed.up });
    }
    if (blocks.length < 2) return `<svg class="rc-spark" viewBox="0 0 100 24"></svg>`;
    const z0 = Math.min(...blocks.map(b => b.z)), z1 = Math.max(z0 + 1, ...blocks.map(b => b.z));
    const y0 = Math.min(...blocks.map(b => b.y)) - 0.5, y1 = Math.max(y0 + 2, ...blocks.map(b => b.y)) + 0.8;
    const pts = blocks.map(b => {
      const x = 3 + ((b.z - z0) / (z1 - z0)) * 94;
      const y = 21 - ((b.y - y0) / (y1 - y0)) * 18;
      return `${x.toFixed(1)},${y.toFixed(1)}`;
    }).join(" ");
    const dots = blocks.filter(b => b.up).map(b => {
      const x = 3 + ((b.z - z0) / (z1 - z0)) * 94;
      const y = 21 - ((b.y - y0) / (y1 - y0)) * 18;
      return `<circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="1.7" fill="#f59e0b"/>`;
    }).join("");
    return `<svg class="rc-spark" viewBox="0 0 100 24" preserveAspectRatio="none">
      <polyline fill="none" stroke="#38bdf8" stroke-width="1.5" points="${pts}"/>
      ${dots}
    </svg>`;
  }

  function renderSidebar() {
    const root = $("run-list");
    root.innerHTML = "";
    const groups = new Map();
    for (const r of replays) {
      const g = r.group || "Other";
      if (!groups.has(g)) groups.set(g, []);
      groups.get(g).push(r);
    }
    for (const [gName, items] of groups.entries()) {
      const gt = document.createElement("div");
      gt.className = "group-title";
      gt.innerHTML = `<span>${gName}</span><span>${items.length}</span>`;
      root.appendChild(gt);
      for (const r of items) {
        const s = r.summary;
        const el = document.createElement("div");
        el.className = "run-card" + (r === active ? " active" : "") + (s.id === pickedId ? " starred" : "");
        const climbPct = Math.round((s.up_ratio || 0) * 100);
        const mps = (s.speed_mps || (s.avg_speed * 20)).toFixed(1);
        const stressTag = s.stress_clean ? `<span class="tag ok">${s.stress_clean} pass</span>` : "";
        const failTag = s.fell ? `<span class="tag fail">FELL</span>` : (s.ghosts > 0 ? `<span class="tag fail">${s.ghosts} ghost</span>` : "");
        el.innerHTML = `
          <div class="rc-top">
            <span class="rc-name">${s.id === pickedId ? "⭐ " : ""}${s.name}</span>
          </div>
          <div class="rc-sub">${s.tagline || s.source || ""}</div>
          ${buildSparkSvg(r)}
          <div class="rc-tags">
            <span class="tag ok">${s.blocks} blk</span>
            <span class="tag up">${climbPct}% climb</span>
            <span class="tag">${mps} m/s</span>
            <span class="tag">${Math.round(s.max_frame_deg_s || 0)}°/s</span>
            ${stressTag}${failTag}
          </div>`;
        el.onclick = () => selectRun(r);
        root.appendChild(el);
      }
    }
  }

  // 1st-person 3d perspective projection using exact mc 1.8.9 camera basis!
  function drawPOV() {
    const { ctx, w, h } = resizeCanvas($("cv-pov"));
    const frames = active.frames;
    if (!frames.length) return;
    const f = frames[curTick];
    const blocks = buildWorldAt(active, curTick);

    // sky-to-void gradient
    const sky = ctx.createLinearGradient(0, 0, 0, h);
    sky.addColorStop(0, "#10203a");
    sky.addColorStop(0.52, "#192944");
    sky.addColorStop(1, "#080b11");
    ctx.fillStyle = sky;
    ctx.fillRect(0, 0, w, h);

    const eyeX = f.pos[0];
    const eyeY = f.pos[1] + (f.snk ? 1.54 : 1.62);
    const eyeZ = f.pos[2];
    const yr = (f.rot[0] * Math.PI) / 180;
    const pr = (f.rot[1] * Math.PI) / 180;
    const sy = Math.sin(yr), cy = Math.cos(yr), sp = Math.sin(pr), cp = Math.cos(pr);

    // mc 1.8.9 camera orthonormal vectors
    const fwd = [-sy * cp, -sp, cy * cp];
    const right = [-cy, 0, -sy];
    const up = [-sy * sp, cp, cy * sp];
    const focal = h * 0.62; // ~80 deg vertical fov feel

    function project(px, py, pz) {
      const dx = px - eyeX, dy = py - eyeY, dz = pz - eyeZ;
      const cz = dx * fwd[0] + dy * fwd[1] + dz * fwd[2];
      if (cz <= 0.12) return null;
      const cx = dx * right[0] + dy * right[1] + dz * right[2];
      const cyy = dx * up[0] + dy * up[1] + dz * up[2];
      return [w * 0.5 + (cx / cz) * focal, h * 0.5 - (cyy / cz) * focal, cz];
    }

    // draw horizon pitch line so camera rotation arc feels tangible!
    ctx.strokeStyle = "rgba(148,163,184,0.16)";
    ctx.lineWidth = 1;
    const horY = h * 0.5 + Math.tan(pr) * focal;
    if (horY > 0 && horY < h) {
      ctx.beginPath(); ctx.moveTo(0, horY); ctx.lineTo(w, horY); ctx.stroke();
    }

    // painter's algorithm depth sort of nearby blocks
    const nearBlocks = blocks.filter(b => {
      const dist = Math.hypot((b.x + 0.5) - eyeX, (b.y + 0.5) - eyeY, (b.z + 0.5) - eyeZ);
      return dist <= 12.0;
    }).sort((a, b) => {
      const da = (a.x + 0.5 - eyeX) ** 2 + (a.y + 0.5 - eyeY) ** 2 + (a.z + 0.5 - eyeZ) ** 2;
      const db = (b.x + 0.5 - eyeX) ** 2 + (b.y + 0.5 - eyeY) ** 2 + (b.z + 0.5 - eyeZ) ** 2;
      return db - da;
    });

    const cubeFaces = [
      { name: "up",    n: [0,1,0],  verts: [[0,1,0],[1,1,0],[1,1,1],[0,1,1]], shade: 1.0 },
      { name: "down",  n: [0,-1,0], verts: [[0,0,0],[0,0,1],[1,0,1],[1,0,0]], shade: 0.5 },
      { name: "south", n: [0,0,1],  verts: [[0,0,1],[0,1,1],[1,1,1],[1,0,1]], shade: 0.85 },
      { name: "north", n: [0,0,-1], verts: [[1,0,0],[1,1,0],[0,1,0],[0,0,0]], shade: 0.72 },
      { name: "east",  n: [1,0,0],  verts: [[1,0,1],[1,1,1],[1,1,0],[1,0,0]], shade: 0.78 },
      { name: "west",  n: [-1,0,0], verts: [[0,0,0],[0,1,0],[0,1,1],[0,0,1]], shade: 0.78 },
    ];

    for (const b of nearBlocks) {
      const baseRgb = b.type === "up" ? [245, 158, 11]
        : b.type === "ghost" ? [248, 113, 113]
        : b.type === "init" ? [100, 116, 139]
        : [56, 189, 248];
      const justPlaced = (b.t === curTick);
      const isAimedBlock = f.ray && f.ray.p && f.ray.p[0] === b.x && f.ray.p[1] === b.y && f.ray.p[2] === b.z;

      for (const fc of cubeFaces) {
        // backface cull relative to eye
        const fcx = b.x + 0.5 + fc.n[0] * 0.5 - eyeX;
        const fcy = b.y + 0.5 + fc.n[1] * 0.5 - eyeY;
        const fcz = b.z + 0.5 + fc.n[2] * 0.5 - eyeZ;
        if (fcx * fc.n[0] + fcy * fc.n[1] + fcz * fc.n[2] >= 0) continue;

        const pts = fc.verts.map(v => project(b.x + v[0], b.y + v[1], b.z + v[2]));
        if (pts.some(p => p === null)) continue;

        ctx.beginPath();
        ctx.moveTo(pts[0][0], pts[0][1]);
        for (let k = 1; k < 4; k++) ctx.lineTo(pts[k][0], pts[k][1]);
        ctx.closePath();

        const alpha = b.type === "ghost" ? 0.25 : (justPlaced ? 0.90 : 0.72);
        const r = Math.min(255, Math.round(baseRgb[0] * fc.shade));
        const g = Math.min(255, Math.round(baseRgb[1] * fc.shade));
        const bl = Math.min(255, Math.round(baseRgb[2] * fc.shade));
        ctx.fillStyle = `rgba(${r},${g},${bl},${alpha})`;
        ctx.fill();

        const targetHighlight = isAimedBlock && f.ray.f === fc.name;
        ctx.strokeStyle = justPlaced ? "#ffffff" : (targetHighlight ? "#fde047" : "rgba(15,23,42,0.75)");
        ctx.lineWidth = justPlaced || targetHighlight ? 2.0 : 1.0;
        ctx.stroke();
      }
    }

    // draw crosshair target click dot if ray hits a block face
    if (f.ray && f.ray.hit) {
      const hp = project(f.ray.hit[0], f.ray.hit[1], f.ray.hit[2]);
      if (hp) {
        ctx.fillStyle = f.placed ? "#fbbf24" : "#34d399";
        ctx.beginPath(); ctx.arc(hp[0], hp[1], f.placed ? 5 : 3.2, 0, Math.PI * 2); ctx.fill();
      }
    }

    // minecraft center crosshair + placement flash ring
    const midX = w * 0.5, midY = h * 0.5;
    if (f.placed) {
      ctx.strokeStyle = f.placed.up ? "#fbbf24" : "#38bdf8";
      ctx.lineWidth = 2;
      ctx.beginPath(); ctx.arc(midX, midY, 12, 0, Math.PI * 2); ctx.stroke();
    }
    ctx.strokeStyle = "rgba(255,255,255,0.9)";
    ctx.lineWidth = 1.6;
    ctx.beginPath();
    ctx.moveTo(midX - 8, midY); ctx.lineTo(midX + 8, midY);
    ctx.moveTo(midX, midY - 8); ctx.lineTo(midX, midY + 8);
    ctx.stroke();

    $("pov-meta").textContent = `Yaw ${f.rot[0].toFixed(1)}° | Pit ${f.rot[1].toFixed(1)}°`;
  }

  function drawSideView() {
    const { ctx, w, h } = resizeCanvas($("cv-side"));
    ctx.clearRect(0, 0, w, h);
    const frames = active.frames;
    if (!frames.length) return;
    const f = frames[curTick];
    const blocks = buildWorldAt(active, curTick);

    let minZ = Infinity, maxZ = -Infinity, minY = Infinity, maxY = -Infinity;
    for (const fr of frames) {
      minZ = Math.min(minZ, fr.pos[2]); maxZ = Math.max(maxZ, fr.pos[2]);
      minY = Math.min(minY, fr.pos[1]); maxY = Math.max(maxY, fr.pos[1]);
    }
    const spanZ = Math.max(12, Math.min(22, (maxZ - minZ) + 4));
    const camZ = (maxZ - minZ <= 18) ? (minZ + maxZ) * 0.5 : f.pos[2] + 1.0;
    const z0 = camZ - spanZ * 0.5, z1 = camZ + spanZ * 0.5;
    const y0 = Math.min(68.2, minY - 1.5), y1 = Math.max(y0 + 7.5, maxY + 3.0);

    const sx = z => ((z - z0) / (z1 - z0)) * (w - 36) + 26;
    const sy = y => h - 22 - ((y - y0) / (y1 - y0)) * (h - 32);

    ctx.strokeStyle = "rgba(255,255,255,0.05)";
    ctx.fillStyle = "#64748b";
    ctx.font = "10px ui-monospace, monospace";
    for (let z = Math.floor(z0); z <= Math.ceil(z1); z += 2) {
      const x = sx(z); ctx.beginPath(); ctx.moveTo(x, 6); ctx.lineTo(x, h - 20); ctx.stroke();
      ctx.fillText(String(z), x - 4, h - 7);
    }
    for (let y = Math.floor(y0); y <= Math.ceil(y1); y++) {
      const py = sy(y); ctx.beginPath(); ctx.moveTo(24, py); ctx.lineTo(w - 6, py); ctx.stroke();
      ctx.fillText(String(y), 4, py + 3);
    }

    blocks.sort((a, b) => Math.abs(b.x) - Math.abs(a.x));
    for (const b of blocks) {
      if (b.z + 1 < z0 || b.z > z1) continue;
      const bx = sx(b.z), by = sy(b.y + 1), bw = sx(b.z + 1) - bx, bh = sy(b.y) - by;
      ctx.fillStyle = b.type === "up" ? (b.t === curTick ? "rgba(245,158,11,0.95)" : "rgba(245,158,11,0.55)")
        : b.type === "ghost" ? "rgba(248,113,113,0.22)"
        : b.type === "init" ? "rgba(100,116,139,0.45)"
        : (b.t === curTick ? "rgba(56,189,248,0.95)" : "rgba(56,189,248,0.45)");
      ctx.strokeStyle = b.type === "up" ? "#fbbf24" : b.type === "ghost" ? "#f87171" : (b.type === "init" ? "#64748b" : "#38bdf8");
      ctx.fillRect(bx, by, bw, bh);
      ctx.strokeRect(bx, by, bw, bh);
    }

    // arc trail
    ctx.strokeStyle = "rgba(167,139,250,0.65)";
    ctx.lineWidth = 1.6;
    ctx.setLineDash([4, 3]);
    ctx.beginPath();
    for (let i = 0; i <= curTick; i++) {
      const fr = frames[i];
      if (i === 0) ctx.moveTo(sx(fr.pos[2]), sy(fr.pos[1]));
      else ctx.lineTo(sx(fr.pos[2]), sy(fr.pos[1]));
    }
    ctx.stroke();
    ctx.setLineDash([]);

    const px = sx(f.pos[2] - 0.3), py = sy(f.pos[1] + 1.8), pw = sx(f.pos[2] + 0.3) - px, ph = sy(f.pos[1]) - py;
    ctx.fillStyle = f.snk ? "rgba(248,113,113,0.35)" : (f.gnd ? "rgba(52,211,153,0.35)" : "rgba(56,189,248,0.30)");
    ctx.strokeStyle = f.snk ? "#f87171" : (f.gnd ? "#34d399" : "#e0f2fe");
    ctx.lineWidth = 2;
    ctx.fillRect(px, py, pw, ph);
    ctx.strokeRect(px, py, pw, ph);

    const ex = sx(f.pos[2]), ey = sy(f.pos[1] + 1.62);
    if (f.ray && f.ray.hit) {
      ctx.strokeStyle = f.placed ? "#fbbf24" : "#34d399";
      ctx.lineWidth = f.placed ? 2.2 : 1.3;
      ctx.beginPath(); ctx.moveTo(ex, ey); ctx.lineTo(sx(f.ray.hit[2]), sy(f.ray.hit[1])); ctx.stroke();
    }
  }

  function drawTopView() {
    const { ctx, w, h } = resizeCanvas($("cv-top"));
    ctx.clearRect(0, 0, w, h);
    const frames = active.frames;
    if (!frames.length) return;
    const f = frames[curTick];
    const blocks = buildWorldAt(active, curTick);

    let minZ = Infinity, maxZ = -Infinity;
    for (const fr of frames) { minZ = Math.min(minZ, fr.pos[2]); maxZ = Math.max(maxZ, fr.pos[2]); }
    const spanZ = Math.max(10, Math.min(18, maxZ - minZ + 3));
    const camZ = (maxZ - minZ <= 15) ? (minZ + maxZ) * 0.5 : f.pos[2] + 1.0;
    const z0 = camZ - spanZ * 0.5, z1 = camZ + spanZ * 0.5;
    const x0 = -1.8, x1 = 2.8;
    const sx = x => ((x - x0) / (x1 - x0)) * (w - 20) + 10;
    const sy = z => h - 14 - ((z - z0) / (z1 - z0)) * (h - 24);

    ctx.strokeStyle = "rgba(56,189,248,0.2)";
    ctx.setLineDash([4, 4]);
    ctx.beginPath(); ctx.moveTo(sx(0.5), 6); ctx.lineTo(sx(0.5), h - 12); ctx.stroke();
    ctx.setLineDash([]);

    const topMap = new Map();
    for (const b of blocks) {
      if (b.z + 1 < z0 || b.z > z1) continue;
      const k = `${b.x},${b.z}`;
      const p = topMap.get(k);
      if (!p || b.y >= p.y) topMap.set(k, b);
    }
    for (const b of topMap.values()) {
      const rx = sx(b.x), ry = sy(b.z + 1), rw = sx(b.x + 1) - rx, rh = sy(b.z) - ry;
      ctx.fillStyle = b.type === "up" ? "rgba(245,158,11,0.5)" : b.type === "init" ? "rgba(100,116,139,0.4)" : "rgba(56,189,248,0.4)";
      ctx.strokeStyle = b.t === curTick ? "#fff" : "rgba(255,255,255,0.22)";
      ctx.fillRect(rx, ry, rw, rh); ctx.strokeRect(rx, ry, rw, rh);
    }
    ctx.strokeStyle = "rgba(167,139,250,0.7)";
    ctx.lineWidth = 1.6;
    ctx.beginPath();
    for (let i = 0; i <= curTick; i++) {
      const fr = frames[i];
      if (i === 0) ctx.moveTo(sx(fr.pos[0]), sy(fr.pos[2]));
      else ctx.lineTo(sx(fr.pos[0]), sy(fr.pos[2]));
    }
    ctx.stroke();

    const px = sx(f.pos[0] - 0.3), py = sy(f.pos[2] + 0.3), pw = sx(f.pos[0] + 0.3) - px, ph = sy(f.pos[2] - 0.3) - py;
    ctx.fillStyle = f.gnd ? "rgba(52,211,153,0.5)" : "rgba(56,189,248,0.45)";
    ctx.strokeStyle = "#fff";
    ctx.fillRect(px, py, pw, ph); ctx.strokeRect(px, py, pw, ph);

    const yr = (f.rot[0] * Math.PI) / 180;
    ctx.strokeStyle = "#fbbf24";
    ctx.lineWidth = 2;
    ctx.beginPath();
    ctx.moveTo(sx(f.pos[0]), sy(f.pos[2]));
    ctx.lineTo(sx(f.pos[0] - Math.sin(yr) * 0.9), sy(f.pos[2] + Math.cos(yr) * 0.9));
    ctx.stroke();

    $("top-meta").textContent = `x=${f.pos[0].toFixed(2)}`;
  }

  function drawChart(cvId, seriesList, yMin, yMax) {
    const { ctx, w, h } = resizeCanvas($(cvId));
    ctx.clearRect(0, 0, w, h);
    const n = active.frames.length;
    if (n < 2) return;
    const padL = 28, padR = 6, padT = 6, padB = 12;
    const sx = i => padL + (i / (n - 1)) * (w - padL - padR);
    const sy = v => padT + (1 - (v - yMin) / Math.max(1e-6, yMax - yMin)) * (h - padT - padB);
    ctx.fillStyle = "#64748b"; ctx.font = "9px ui-monospace, monospace";
    ctx.fillText(String(yMax), 2, padT + 7); ctx.fillText(String(yMin), 2, h - padB);
    if (yMin < 0 && yMax > 0) {
      ctx.strokeStyle = "rgba(255,255,255,0.1)";
      ctx.beginPath(); ctx.moveTo(padL, sy(0)); ctx.lineTo(w - padR, sy(0)); ctx.stroke();
    }
    for (const s of seriesList) {
      ctx.strokeStyle = s.color; ctx.lineWidth = 1.4; ctx.beginPath();
      for (let i = 0; i < n; i++) {
        const x = sx(i), y = sy(Math.max(yMin, Math.min(yMax, s.fn(active.frames[i]))));
        if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
      }
      ctx.stroke();
    }
    const cx = sx(curTick);
    ctx.strokeStyle = "rgba(255,255,255,0.45)";
    ctx.beginPath(); ctx.moveTo(cx, padT); ctx.lineTo(cx, h - padB); ctx.stroke();
  }

  function renderPanels() {
    const f = active.frames[curTick];
    const s = active.summary;
    $("tick-label").textContent = `${curTick} / ${Math.max(0, active.frames.length - 1)}`;
    $("scrubber").value = curTick;
    $("rot-now").textContent = `Yaw ${f.rot[0].toFixed(0)}° | Pit ${f.rot[1].toFixed(0)}°`;
    $("spd-now").textContent = `${(f.spd * 20).toFixed(1)} m/s`;
    $("phase-pill").textContent = f.phase;
    $("phase-pill").className = "pill " + (f.phase === "PLACE" ? "warn" : (f.gnd ? "good" : "info"));

    const [fi, si, ji] = f.in || [0, 0, 0];
    document.querySelectorAll("#live-keys .key").forEach(el => {
      const k = el.dataset.k;
      el.classList.toggle("on", (k==="W"&&fi>0)||(k==="S"&&fi<0)||(k==="A"&&si>0)||(k==="D"&&si<0)||(k==="J"&&ji>0));
    });
    document.querySelectorAll("#live-keys2 .key").forEach(el => {
      const k = el.dataset.k;
      el.classList.toggle("on", (k==="SPR"&&f.spr)||(k==="SNK"&&f.snk));
    });

    const mps = (s.speed_mps || (s.avg_speed * 20)).toFixed(2);
    const climbPct = Math.round((s.up_ratio || 0) * 100);
    const acClean = (s.penalties || []).length === 0 && !s.fell && s.sneak_ticks === 0;
    $("score-pill").textContent = acClean ? "AC Clean" : (s.fell ? "FELL" : "Flag Risk");
    $("score-pill").className = "pill " + (acClean ? "good" : "bad");

    $("vibe-box").innerHTML = `
      <div class="vibe-row"><span>Pace</span><span>${mps} m/s</span></div>
      <div class="vibe-row"><span>Climb Wave</span><span>${s.up_blocks}/${s.blocks} (${climbPct}%)</span></div>
      <div class="vibe-row"><span>Camera Peak</span><span>${Math.round(s.max_frame_deg_s || 0)} deg/s</span></div>
      <div class="vibe-row"><span>Stress Pass</span><span>${s.stress_clean || (s.fell ? "Failed" : "Recorded")}</span></div>
      <div class="vibe-row"><span>Latency</span><span>${s.ping_ms >= 0 ? s.ping_ms + " ms" : "Real Server"}</span></div>`;

    $("btn-pick").classList.toggle("picked", s.id === pickedId);
    $("btn-pick").textContent = s.id === pickedId ? "⭐ Selected! (Copy Config)" : "⭐ Pick This Style";
    $("hdr-active-vibe").textContent = `${s.name} • ${mps} m/s • ${climbPct}% climb`;
  }

  function buildEventStrip() {
    const strip = $("event-strip");
    strip.innerHTML = "";
    const n = Math.max(1, active.frames.length - 1);
    active.frames.forEach((f, i) => {
      if (f.placed) {
        const d = document.createElement("div");
        d.className = "ev-dot";
        d.style.left = `${(i / n) * 100}%`;
        d.style.background = f.placed.up ? "#f59e0b" : "#38bdf8";
        strip.appendChild(d);
      }
      if (f.ghost) {
        const d = document.createElement("div");
        d.className = "ev-dot";
        d.style.left = `${(i / n) * 100}%`;
        d.style.background = "#f87171";
        d.style.width = "5px";
        strip.appendChild(d);
      }
    });
  }

  function renderAll() {
    drawPOV();
    drawSideView();
    drawTopView();
    drawChart("cv-rot", [
      { color: "#38bdf8", fn: f => f.rot[0] },
      { color: "#f59e0b", fn: f => f.rot[1] },
      { color: "#f87171", fn: f => f.dYaw },
    ], -190, 190);
    drawChart("cv-spd", [{ color: "#34d399", fn: f => f.spd }], 0, 0.35);
    renderPanels();
  }

  function selectRun(r) {
    active = r;
    curTick = 0;
    $("scrubber").max = Math.max(0, r.frames.length - 1);
    $("side-title").textContent = `${r.summary.name}`;
    buildEventStrip();
    renderSidebar();
    renderAll();
  }

  $("btn-play").onclick = () => { playing = !playing; $("btn-play").textContent = playing ? "Pause" : "Play"; };
  $("btn-prev").onclick = () => { playing = false; $("btn-play").textContent = "Play"; curTick = Math.max(0, curTick - 1); renderAll(); };
  $("btn-next").onclick = () => { playing = false; $("btn-play").textContent = "Play"; curTick = Math.min(active.frames.length - 1, curTick + 1); renderAll(); };
  $("btn-restart").onclick = () => { curTick = 0; renderAll(); };
  $("scrubber").oninput = e => { curTick = Number(e.target.value); renderAll(); };
  $("speed-sel").onchange = e => { speed = Number(e.target.value); };
  $("btn-slow").onclick = () => {
    speed = speed < 0.8 ? 1.0 : 0.35;
    $("speed-sel").value = speed < 0.8 ? "0.25" : "1";
    $("btn-slow").textContent = speed < 0.8 ? "Normal 1x" : "Slow-Mo POV";
  };

  $("btn-pick").onclick = async () => {
    const s = active.summary;
    pickedId = s.id;
    renderSidebar();
    renderPanels();
    const payload = {
      picked_name: s.name,
      picked_id: s.id,
      archetype: active.archetype,
      config: active.massive_cfg || active.config || s.source,
    };
    const txt = JSON.stringify(payload, null, 2);
    try { await navigator.clipboard.writeText(txt); } catch (_) {}
    const toast = $("toast");
    toast.innerHTML = `<b>⭐ Picked: ${s.name}</b><br>Copied preset JSON to clipboard! Tell me this name and I will lock it into SmoothTelly + TellyBridge right away.`;
    toast.style.display = "block";
    setTimeout(() => { toast.style.display = "none"; }, 5500);
  };

  window.addEventListener("resize", renderAll);
  window.addEventListener("keydown", e => {
    if (e.code === "Space") { e.preventDefault(); $("btn-play").click(); }
    if (e.code === "ArrowLeft") $("btn-prev").click();
    if (e.code === "ArrowRight") $("btn-next").click();
  });

  function loop(ts) {
    if (!lastTs) lastTs = ts;
    const dt = ts - lastTs;
    lastTs = ts;
    if (playing && active.frames.length > 1) {
      accMs += dt * speed;
      const stepMs = 50;
      if (accMs >= stepMs) {
        const steps = Math.floor(accMs / stepMs);
        accMs -= steps * stepMs;
        curTick = (curTick + steps) % active.frames.length;
        renderAll();
      }
    }
    requestAnimationFrame(loop);
  }

  if (active) {
    selectRun(active);
    requestAnimationFrame(loop);
  }
})();
</script>
</body>
</html>
"""


if __name__ == "__main__":
    build_viewer_bundle()
