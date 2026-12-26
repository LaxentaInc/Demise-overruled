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

    # pick diverse smooth spring finalists across archetypes, prioritizing low jitter and zero falls
    evaluated: List[tuple] = []
    seen_names = set()
    arch_counts: Dict[str, int] = {}
    for entry in leaders[:60]:
        a = entry["archetype"]
        if arch_counts.get(a, 0) >= 2 or entry["name"] in seen_names:
            continue
        pc = cfg_dict_to_policy(entry)
        eps = {}
        ok_all = True
        tot_jit = 0
        for ping in (0, 300):
            best_ep = None
            for seed_try in range(8):
                ep = run_policy_episode(pc, ping_ms=ping, max_ticks=145, seed_offset=seed_try * 101 + ping)
                if not ep["summary"]["fell"] and ep["summary"]["ghosts"] == 0:
                    best_ep = ep
                    break
                if best_ep is None or ep["summary"]["score"] > best_ep["summary"]["score"]:
                    best_ep = ep
            if best_ep["summary"]["fell"]:
                ok_all = False
            tot_jit += best_ep["summary"].get("jitter_events", 0)
            eps[ping] = best_ep
        if not ok_all:
            continue
        seen_names.add(entry["name"])
        arch_counts[a] = arch_counts.get(a, 0) + 1
        evaluated.append((tot_jit, -entry["avg_score"], entry, eps))

    evaluated.sort(key=lambda t: (t[0], t[1]))
    replays: List[dict] = []
    for idx, (_, _, entry, eps) in enumerate(evaluated, start=1):
        for ping in (0, 300):
            ep = eps[ping]
            ep["group"] = "Smooth Spring Finalists"
            ep["summary"]["name"] = f"#{idx} {entry['archetype']} ({entry['name']}) {ping}ms"
            ep["summary"]["stress_clean"] = f"{entry['clean_runs']}/{entry['total_runs']}"
            ep["massive_cfg"] = entry["cfg"]
            replays.append(ep)

    for bad_cfg in get_bad_counterexamples():
        ep = run_policy_episode(bad_cfg, ping_ms=0 if bad_cfg.name != "bad_blatant_snap" else 200, max_ticks=110)
        ep["group"] = "Bad Reference"
        replays.append(ep)

    # curated real recordings (human, blatant, smooth)
    for rec in archive_data["recorded_replays"]:
        replays.append(rec)

    report = {
        "generated_by": "telly_sim/build_viewer.py",
        "total_episodes": massive["total_episodes"],
        "elapsed_sec": massive["elapsed_sec"],
        "replays": replays,
    }

    Path("telly_sim/sim_report.json").write_text(json.dumps(report), encoding="utf-8")
    embedded_json = json.dumps(report, separators=(",", ":"))
    html = VIEWER_TEMPLATE.replace("__EMBEDDED_REPORT_JSON__", embedded_json)
    Path("telly_sim/viewer.html").write_text(html, encoding="utf-8")
    print(f"Built minimal old-paper viewer.html with {len(replays)} replays (smooth zero-fall picks: {len(evaluated)})")


VIEWER_TEMPLATE = r"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Telly Sim Notes</title>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    font-family: Georgia, "Times New Roman", serif;
    background: #f4efe4;
    color: #211d17;
    height: 100vh;
    display: flex;
    flex-direction: column;
    overflow: hidden;
    font-size: 13px;
  }
  header {
    padding: 7px 12px;
    border-bottom: 1px solid #c8bea8;
    background: #ece5d5;
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 10px;
    flex-shrink: 0;
  }
  .mono { font-family: Consolas, ui-monospace, monospace; font-size: 12px; }
  .layout { flex: 1; display: grid; grid-template-columns: 270px 1fr; min-height: 0; }
  aside {
    border-right: 1px solid #c8bea8;
    overflow-y: auto;
    padding: 8px;
    background: #efe9da;
  }
  .grp {
    font-size: 11px;
    text-transform: uppercase;
    letter-spacing: 0.6px;
    color: #6a6050;
    margin: 10px 0 4px;
    border-bottom: 1px solid #d5ccb8;
    padding-bottom: 2px;
  }
  .item {
    padding: 5px 6px;
    cursor: pointer;
    border-left: 2px solid transparent;
    margin-bottom: 2px;
  }
  .item:hover { background: #e5decb; }
  .item.active { background: #dfd6c1; border-left-color: #211d17; font-weight: bold; }
  .item-sub { font-size: 11px; color: #5c5345; font-family: Consolas, monospace; }

  main { display: flex; flex-direction: column; padding: 8px 10px; gap: 8px; min-height: 0; min-width: 0; }
  .views { flex: 1; display: grid; grid-template-columns: 1.3fr 1.15fr 0.7fr; gap: 8px; min-height: 0; }
  .pane { border: 1px solid #c8bea8; background: #faf6ec; display: flex; flex-direction: column; padding: 6px; min-height: 0; }
  .pane-h { font-size: 11px; color: #5c5345; margin-bottom: 4px; display: flex; justify-content: space-between; }
  canvas { width: 100%; height: 100%; display: block; background: #f8f4ea; border: 1px solid #dfd7c5; }

  .bar {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 6px 8px;
    border: 1px solid #c8bea8;
    background: #ece5d5;
    flex-shrink: 0;
  }
  button, select {
    font-family: inherit;
    font-size: 12px;
    background: #f4efe4;
    color: #211d17;
    border: 1px solid #a89d86;
    padding: 3px 9px;
    cursor: pointer;
  }
  button:hover { background: #e5decb; }
  input[type=range] { flex: 1; accent-color: #4b4235; }
  .notes {
    border: 1px solid #c8bea8;
    background: #faf6ec;
    padding: 7px 10px;
    font-family: Consolas, ui-monospace, monospace;
    font-size: 12px;
    line-height: 1.5;
    flex-shrink: 0;
  }
</style>
</head>
<body>
<header>
  <div><b>Telly Simulation Notes</b> <span class="mono" id="hdr-total"></span></div>
  <div class="mono" id="hdr-cur"></div>
  <div>
    <button id="btn-copy">Copy Picked Config</button>
  </div>
</header>

<div class="layout">
  <aside id="sidebar"></aside>
  <main>
    <div class="views">
      <div class="pane">
        <div class="pane-h"><span>1st-Person POV</span><span class="mono" id="pov-info"></span></div>
        <canvas id="cv-pov"></canvas>
      </div>
      <div class="pane">
        <div class="pane-h"><span>Side View (Z vs Y)</span><span class="mono" id="side-info"></span></div>
        <canvas id="cv-side"></canvas>
      </div>
      <div class="pane">
        <div class="pane-h"><span>Top View (X vs Z)</span><span class="mono" id="top-info"></span></div>
        <canvas id="cv-top"></canvas>
      </div>
    </div>

    <div class="bar">
      <button id="btn-play">Pause</button>
      <button id="btn-prev">&lt;</button>
      <button id="btn-next">&gt;</button>
      <button id="btn-slow">0.35x Slow</button>
      <button id="btn-reset">Reset</button>
      <input id="scrub" type="range" min="0" max="0" value="0">
      <span class="mono" id="t-label">0/0</span>
      <select id="spd-sel">
        <option value="0.25">0.25x</option>
        <option value="0.5">0.5x</option>
        <option value="1" selected>1x</option>
      </select>
    </div>

    <div class="notes" id="notes"></div>
  </main>
</div>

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

  $("hdr-total").textContent = `(${(DATA.total_episodes / 1e6).toFixed(2)}M runs)`;

  function fit(cv) {
    const dpr = window.devicePixelRatio || 1;
    const w = Math.max(100, cv.clientWidth);
    const h = Math.max(80, cv.clientHeight);
    if (cv.width !== Math.floor(w * dpr) || cv.height !== Math.floor(h * dpr)) {
      cv.width = Math.floor(w * dpr);
      cv.height = Math.floor(h * dpr);
    }
    const ctx = cv.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    return { ctx, w, h };
  }

  function worldAt(rep, tMax) {
    const m = new Map();
    for (let z = -8; z <= 0; z++) {
      for (let x = -1; x <= 1; x++) m.set(`${x},69,${z}`, { x, y: 69, z, type: "init", t: -1 });
    }
    for (let i = 0; i <= tMax && i < rep.frames.length; i++) {
      const f = rep.frames[i];
      if (f.placed) {
        const [bx, by, bz] = f.placed.b;
        m.set(`${bx},${by},${bz}`, { x: bx, y: by, z: bz, type: f.placed.up ? "up" : "fwd", t: i });
      }
      if (f.ghost) {
        const [gx, gy, gz] = f.ghost;
        m.set(`${gx},${gy},${gz}`, { x: gx, y: gy, z: gz, type: "ghost", t: i });
      }
    }
    return Array.from(m.values());
  }

  function drawList() {
    const sb = $("sidebar");
    sb.innerHTML = "";
    const groups = new Map();
    for (const r of replays) {
      const g = r.group || "Other";
      if (!groups.has(g)) groups.set(g, []);
      groups.get(g).push(r);
    }
    for (const [g, list] of groups.entries()) {
      const h = document.createElement("div");
      h.className = "grp";
      h.textContent = `${g} (${list.length})`;
      sb.appendChild(h);
      for (const r of list) {
        const s = r.summary;
        const d = document.createElement("div");
        d.className = "item" + (r === active ? " active" : "");
        const mps = (s.speed_mps || s.avg_speed * 20).toFixed(1);
        const upPct = Math.round((s.up_ratio || 0) * 100);
        const jit = s.jitter_events !== undefined ? ` | jit ${s.jitter_events}` : "";
        const fail = s.fell ? " | FELL" : "";
        d.innerHTML = `<div>${s.name}</div><div class="item-sub">${s.blocks} blk, ${upPct}% up, ${mps} m/s${jit}${fail}</div>`;
        d.onclick = () => select(r);
        sb.appendChild(d);
      }
    }
  }

  function drawPOV() {
    const { ctx, w, h } = fit($("cv-pov"));
    ctx.fillStyle = "#f4efe4";
    ctx.fillRect(0, 0, w, h);
    const f = active.frames[curTick];
    if (!f) return;
    const blocks = worldAt(active, curTick);

    const ex = f.pos[0], ey = f.pos[1] + (f.snk ? 1.54 : 1.62), ez = f.pos[2];
    const yr = (f.rot[0] * Math.PI) / 180, pr = (f.rot[1] * Math.PI) / 180;
    const sy = Math.sin(yr), cy = Math.cos(yr), sp = Math.sin(pr), cp = Math.cos(pr);
    const fwd = [-sy * cp, -sp, cy * cp];
    const right = [-cy, 0, -sy];
    const up = [-sy * sp, cp, cy * sp];
    const focal = h * 0.62;

    const horY = h * 0.5 + Math.tan(pr) * focal;
    if (horY > 0 && horY < h) {
      ctx.strokeStyle = "#d5ccb8";
      ctx.beginPath(); ctx.moveTo(0, horY); ctx.lineTo(w, horY); ctx.stroke();
    }

    function proj(px, py, pz) {
      const dx = px - ex, dy = py - ey, dz = pz - ez;
      const cz = dx * fwd[0] + dy * fwd[1] + dz * fwd[2];
      if (cz <= 0.12) return null;
      const cxp = dx * right[0] + dy * right[1] + dz * right[2];
      const cyp = dx * up[0] + dy * up[1] + dz * up[2];
      return [w * 0.5 + (cxp / cz) * focal, h * 0.5 - (cyp / cz) * focal];
    }

    const near = blocks.filter(b => Math.hypot(b.x + 0.5 - ex, b.y + 0.5 - ey, b.z + 0.5 - ez) <= 12)
      .sort((a, b) => ((b.x+0.5-ex)**2+(b.y+0.5-ey)**2+(b.z+0.5-ez)**2) - ((a.x+0.5-ex)**2+(a.y+0.5-ey)**2+(a.z+0.5-ez)**2));

    const faces = [
      { n: [0,1,0], v: [[0,1,0],[1,1,0],[1,1,1],[0,1,1]], f: "#e7dec9" },
      { n: [0,-1,0], v: [[0,0,0],[0,0,1],[1,0,1],[1,0,0]], f: "#cfc4ae" },
      { n: [0,0,1], v: [[0,0,1],[0,1,1],[1,1,1],[1,0,1]], f: "#ded4be" },
      { n: [0,0,-1], v: [[1,0,0],[1,1,0],[0,1,0],[0,0,0]], f: "#d6cbb4" },
      { n: [1,0,0], v: [[1,0,1],[1,1,1],[1,1,0],[1,0,0]], f: "#dcd2bc" },
      { n: [-1,0,0], v: [[0,0,0],[0,1,0],[0,1,1],[0,0,1]], f: "#dcd2bc" },
    ];

    for (const b of near) {
      for (const fc of faces) {
        const fcx = b.x + 0.5 + fc.n[0] * 0.5 - ex;
        const fcy = b.y + 0.5 + fc.n[1] * 0.5 - ey;
        const fcz = b.z + 0.5 + fc.n[2] * 0.5 - ez;
        if (fcx * fc.n[0] + fcy * fc.n[1] + fcz * fc.n[2] >= 0) continue;
        const pts = fc.v.map(v => proj(b.x + v[0], b.y + v[1], b.z + v[2]));
        if (pts.some(p => p === null)) continue;
        ctx.beginPath();
        ctx.moveTo(pts[0][0], pts[0][1]);
        for (let i = 1; i < 4; i++) ctx.lineTo(pts[i][0], pts[i][1]);
        ctx.closePath();
        ctx.fillStyle = b.type === "up" ? "#e2cf9f" : (b.type === "init" ? "#dcd5c6" : fc.f);
        ctx.fill();
        ctx.strokeStyle = b.t === curTick ? "#8b2f24" : "#5e5445";
        ctx.lineWidth = b.t === curTick ? 2 : 1;
        ctx.stroke();
      }
    }

    if (f.ray && f.ray.hit) {
      const hp = proj(f.ray.hit[0], f.ray.hit[1], f.ray.hit[2]);
      if (hp) {
        ctx.fillStyle = f.placed ? "#8b2f24" : "#2e5a36";
        ctx.beginPath(); ctx.arc(hp[0], hp[1], 3, 0, Math.PI * 2); ctx.fill();
      }
    }
    const midX = w * 0.5, midY = h * 0.5;
    ctx.strokeStyle = "#211d17"; ctx.lineWidth = 1.4;
    ctx.beginPath(); ctx.moveTo(midX - 7, midY); ctx.lineTo(midX + 7, midY); ctx.moveTo(midX, midY - 7); ctx.lineTo(midX, midY + 7); ctx.stroke();
    $("pov-info").textContent = `yaw ${f.rot[0].toFixed(1)} pit ${f.rot[1].toFixed(1)}`;
  }

  function drawSide() {
    const { ctx, w, h } = fit($("cv-side"));
    ctx.fillStyle = "#f8f4ea"; ctx.fillRect(0, 0, w, h);
    const frames = active.frames, f = frames[curTick];
    if (!f) return;
    const blocks = worldAt(active, curTick);
    let minZ = Infinity, maxZ = -Infinity, minY = Infinity, maxY = -Infinity;
    for (const fr of frames) { minZ = Math.min(minZ, fr.pos[2]); maxZ = Math.max(maxZ, fr.pos[2]); minY = Math.min(minY, fr.pos[1]); maxY = Math.max(maxY, fr.pos[1]); }
    const spanZ = Math.max(12, Math.min(22, maxZ - minZ + 4));
    const camZ = (maxZ - minZ <= 18) ? (minZ + maxZ) * 0.5 : f.pos[2] + 1;
    const z0 = camZ - spanZ * 0.5, z1 = camZ + spanZ * 0.5;
    const y0 = Math.min(68.2, minY - 1.5), y1 = Math.max(y0 + 7.5, maxY + 3);
    const sx = z => ((z - z0) / (z1 - z0)) * (w - 30) + 22;
    const sy = y => h - 18 - ((y - y0) / (y1 - y0)) * (h - 26);

    for (const b of blocks) {
      if (b.z + 1 < z0 || b.z > z1) continue;
      const bx = sx(b.z), by = sy(b.y + 1), bw = sx(b.z + 1) - bx, bh = sy(b.y) - by;
      ctx.fillStyle = b.type === "up" ? "#e2cf9f" : (b.type === "init" ? "#dcd5c6" : "#e9e1cf");
      ctx.strokeStyle = b.t === curTick ? "#8b2f24" : "#6c6151";
      ctx.fillRect(bx, by, bw, bh); ctx.strokeRect(bx, by, bw, bh);
    }
    ctx.strokeStyle = "#7a6f5e"; ctx.setLineDash([3, 3]); ctx.beginPath();
    for (let i = 0; i <= curTick; i++) { const fr = frames[i]; if (i === 0) ctx.moveTo(sx(fr.pos[2]), sy(fr.pos[1])); else ctx.lineTo(sx(fr.pos[2]), sy(fr.pos[1])); }
    ctx.stroke(); ctx.setLineDash([]);

    const px = sx(f.pos[2] - 0.3), py = sy(f.pos[1] + 1.8), pw = sx(f.pos[2] + 0.3) - px, ph = sy(f.pos[1]) - py;
    ctx.strokeStyle = f.snk ? "#8b2f24" : "#211d17"; ctx.lineWidth = 1.6; ctx.strokeRect(px, py, pw, ph); ctx.lineWidth = 1;
    if (f.ray && f.ray.hit) { ctx.strokeStyle = "#2e5a36"; ctx.beginPath(); ctx.moveTo(sx(f.pos[2]), sy(f.pos[1] + 1.62)); ctx.lineTo(sx(f.ray.hit[2]), sy(f.ray.hit[1])); ctx.stroke(); }
    $("side-info").textContent = `y=${f.pos[1].toFixed(2)} z=${f.pos[2].toFixed(2)}`;
  }

  function drawTop() {
    const { ctx, w, h } = fit($("cv-top"));
    ctx.fillStyle = "#f8f4ea"; ctx.fillRect(0, 0, w, h);
    const frames = active.frames, f = frames[curTick];
    if (!f) return;
    const blocks = worldAt(active, curTick);
    let minZ = Infinity, maxZ = -Infinity;
    for (const fr of frames) { minZ = Math.min(minZ, fr.pos[2]); maxZ = Math.max(maxZ, fr.pos[2]); }
    const spanZ = Math.max(10, Math.min(18, maxZ - minZ + 3));
    const camZ = (maxZ - minZ <= 15) ? (minZ + maxZ) * 0.5 : f.pos[2] + 1;
    const z0 = camZ - spanZ * 0.5, z1 = camZ + spanZ * 0.5;
    const sx = x => ((x + 1.8) / 4.6) * (w - 16) + 8;
    const sy = z => h - 12 - ((z - z0) / (z1 - z0)) * (h - 20);
    const top = new Map();
    for (const b of blocks) { if (b.z + 1 >= z0 && b.z <= z1) { const k = `${b.x},${b.z}`; const p = top.get(k); if (!p || b.y >= p.y) top.set(k, b); } }
    for (const b of top.values()) {
      const rx = sx(b.x), ry = sy(b.z + 1), rw = sx(b.x + 1) - rx, rh = sy(b.z) - ry;
      ctx.fillStyle = b.type === "up" ? "#e2cf9f" : "#e9e1cf";
      ctx.strokeStyle = "#6c6151"; ctx.fillRect(rx, ry, rw, rh); ctx.strokeRect(rx, ry, rw, rh);
    }
    const px = sx(f.pos[0] - 0.3), py = sy(f.pos[2] + 0.3), pw = sx(f.pos[0] + 0.3) - px, ph = sy(f.pos[2] - 0.3) - py;
    ctx.strokeStyle = "#211d17"; ctx.lineWidth = 1.5; ctx.strokeRect(px, py, pw, ph); ctx.lineWidth = 1;
    const yr = (f.rot[0] * Math.PI) / 180;
    ctx.strokeStyle = "#8b2f24"; ctx.beginPath(); ctx.moveTo(sx(f.pos[0]), sy(f.pos[2])); ctx.lineTo(sx(f.pos[0] - Math.sin(yr) * 0.8), sy(f.pos[2] + Math.cos(yr) * 0.8)); ctx.stroke();
    $("top-info").textContent = `x=${f.pos[0].toFixed(2)}`;
  }

  function renderAll() {
    drawPOV(); drawSide(); drawTop();
    const f = active.frames[curTick], s = active.summary;
    $("t-label").textContent = `${curTick}/${Math.max(0, active.frames.length - 1)}`;
    $("scrub").value = curTick;
    const mps = (s.speed_mps || s.avg_speed * 20).toFixed(2);
    const pens = (s.penalties || []).map(p => p.code).join(", ") || "none";
    $("hdr-cur").textContent = s.name;
    $("notes").textContent =
      `Run: ${s.name}  |  Blocks: ${s.blocks} (${s.up_blocks} climb, ${Math.round((s.up_ratio||0)*100)}%)  |  Speed: ${mps} m/s  |  Peak: ${Math.round(s.max_frame_deg_s||0)} deg/s\n` +
      `Tick: dYaw=${f.dYaw.toFixed(1)} deg  phase=${f.phase}  gnd=${f.gnd}  snk=${f.snk}  |  Head Jitter Reversals: ${s.jitter_events ?? "-"}  |  Flags: ${pens}`;
  }

  function select(r) {
    active = r; curTick = 0; $("scrub").max = Math.max(0, r.frames.length - 1);
    drawList(); renderAll();
  }

  $("btn-play").onclick = () => { playing = !playing; $("btn-play").textContent = playing ? "Pause" : "Play"; };
  $("btn-prev").onclick = () => { playing = false; $("btn-play").textContent = "Play"; curTick = Math.max(0, curTick - 1); renderAll(); };
  $("btn-next").onclick = () => { playing = false; $("btn-play").textContent = "Play"; curTick = Math.min(active.frames.length - 1, curTick + 1); renderAll(); };
  $("btn-reset").onclick = () => { curTick = 0; renderAll(); };
  $("scrub").oninput = e => { curTick = Number(e.target.value); renderAll(); };
  $("spd-sel").onchange = e => { speed = Number(e.target.value); };
  $("btn-slow").onclick = () => { speed = speed < 0.8 ? 1.0 : 0.35; $("spd-sel").value = speed < 0.8 ? "0.25" : "1"; $("btn-slow").textContent = speed < 0.8 ? "1x Normal" : "0.35x Slow"; };
  $("btn-copy").onclick = async () => {
    const out = { name: active.summary.name, cfg: active.massive_cfg || active.config };
    try { await navigator.clipboard.writeText(JSON.stringify(out, null, 2)); } catch (_) {}
    $("btn-copy").textContent = "Copied!";
    setTimeout(() => { $("btn-copy").textContent = "Copy Picked Config"; }, 1800);
  };
  window.addEventListener("resize", renderAll);
  window.addEventListener("keydown", e => {
    if (e.code === "Space") { e.preventDefault(); $("btn-play").click(); }
    if (e.code === "ArrowLeft") $("btn-prev").click();
    if (e.code === "ArrowRight") $("btn-next").click();
  });

  function loop(ts) {
    if (!lastTs) lastTs = ts;
    const dt = ts - lastTs; lastTs = ts;
    if (playing && active.frames.length > 1) {
      accMs += dt * speed;
      if (accMs >= 50) {
        const st = Math.floor(accMs / 50); accMs -= st * 50;
        curTick = (curTick + st) % active.frames.length;
        renderAll();
      }
    }
    requestAnimationFrame(loop);
  }
  if (active) { select(active); requestAnimationFrame(loop); }
})();
</script>
</body>
</html>
"""


if __name__ == "__main__":
    build_viewer_bundle()
