import math
import random
from dataclasses import dataclass, asdict
from typing import Dict, List, Optional, Tuple

from mc_physics import (
    McWorld,
    SimEntity,
    clamp,
    step_player_tick,
    simulate_spring_rotation,
    simulate_subtick_rotation,
    wrap180,
)
from ac_audit import audit_simulation_run


@dataclass
class PolicyConfig:
    name: str
    archetype: str
    tagline: str
    turn_speed_deg_s: float
    back_speed_deg_s: float
    curve_ease: float
    out_delay_min_t: int
    out_delay_max_t: int
    ground_pause_min_t: int
    ground_pause_max_t: int
    up_step_prob: float
    pitch_base: float
    pitch_jitter: float
    back_yaw_bias: float
    back_yaw_jitter: float
    uv_margin: float
    place_reach_cap: float
    preland_vy: float
    preland_ticks_min: int
    jump_yaw_gate: float
    jump_edge_thresh: float
    sneak_ticks_on_land: int
    mouse_sens: float = 1.0
    flat_lock: bool = False
    wrap360_mode: bool = False
    constant_timing: bool = False
    aim_jitter: float = 0.08
    seed_base: int = 1337


def find_chain_target(
    world: McWorld,
    ent_x: float,
    ent_z: float,
    bridge_y: int,
    allow_up: bool,
    step_down: bool = False,
) -> Optional[Tuple[Tuple[int, int, int], str, bool]]:
    # finds the furthest reachable front block face ahead along +z, optionally stepping up or down
    front_z = None
    best_y = bridge_y
    search_z0 = math.floor(ent_z) - 4
    search_z1 = math.floor(ent_z) + 5

    y_order = (bridge_y, bridge_y - 1, bridge_y - 2) if step_down else (bridge_y + 1, bridge_y, bridge_y - 1)
    # search furthest z first (z outer, y inner) so older raised steps behind never shadow the true front edge
    for z in range(search_z1, search_z0 - 1, -1):
        for y in y_order:
            for x in (0, -1, 1):
                if world.is_solid(x, y, z):
                    front_z = z
                    best_y = y
                    break
            if front_z is not None:
                break
        if front_z is not None:
            break

    if front_z is None:
        return None

    # find frontmost block at best_y starting from front_z (never above ent level if falling below)
    fz = front_z
    while world.is_solid(0, best_y, fz + 1) and fz < math.floor(ent_z) + 5:
        fz += 1

    if allow_up and ent_z <= fz + 1.40 and not world.is_solid(0, best_y + 1, fz):
        return ((0, best_y, fz), "up", True)

    return ((0, best_y, fz), "south", False)


def snap_wasd(fwd: float, strafe: float) -> Tuple[float, float]:
    # snaps continuous forward/strafe projection to valid discrete keyboard states (-1, 0, +1)
    def axis(val: float) -> float:
        if val > 0.36:
            return 1.0
        if val < -0.36:
            return -1.0
        return 0.0

    return axis(fwd), axis(strafe)


def compute_face_aim(
    block_pos: Tuple[int, int, int],
    face: str,
    u: float,
    v: float,
    eye_pos: Tuple[float, float, float],
) -> Tuple[float, float]:
    bx, by, bz = block_pos
    if face == "south":
        tx, ty, tz = bx + u, by + v, bz + 1.0
    elif face == "north":
        tx, ty, tz = bx + u, by + v, float(bz)
    elif face == "east":
        tx, ty, tz = bx + 1.0, by + v, bz + u
    elif face == "west":
        tx, ty, tz = float(bx), by + v, bz + u
    else:  # up
        tx, ty, tz = bx + u, by + 1.0, bz + v

    dx = tx - eye_pos[0]
    dy = ty - eye_pos[1]
    dz = tz - eye_pos[2]
    horiz = math.hypot(dx, dz)
    yaw = math.degrees(math.atan2(dz, dx)) - 90.0
    pitch = clamp(-math.degrees(math.atan2(dy, horiz)), -89.5, 89.5)
    return wrap180(yaw), pitch


def run_policy_episode(
    cfg: PolicyConfig,
    ping_ms: int = 0,
    max_ticks: int = 155,
    seed_offset: int = 0,
) -> dict:
    # runs a full multi-cycle telly chain (target ~28-45 blocks) under exact 1.8.9 physics & ping simulation
    rng = random.Random(cfg.seed_base + seed_offset)
    world = McWorld(start_len=9, base_y=69)
    ent = SimEntity(x=0.5, y=70.0, z=-1.15, vx=0.0, vy=-0.0784, vz=0.14, yaw=0.0, pitch=22.0, on_ground=True)

    # pending server-side block confirmations for ping latency modeling: (confirm_tick, pos, face_dist, uv, prev_by_client)
    pending_server_blocks: List[dict] = []
    server_confirmed = set(world.blocks.keys())

    frames: List[dict] = []
    placements: List[dict] = []
    frame_peaks: List[float] = []
    turn_delays_seen: List[int] = []
    land_pauses_seen: List[int] = []
    cycle_jump_speeds: List[float] = []

    reach_misses = 0
    ghost_reverts = 0
    wrap360_count = 0
    fell = False

    bridge_y = 69
    was_on_ground = True
    air_ticks = 0
    ground_ticks = 0
    cycle_dir = 1.0 if rng.random() < 0.5 else -1.0
    cum_yaw = 0.0  # continuous unwrapped yaw relative to 0 so +-180 crossings never glitch or 360-spin
    vel_yaw = 0.0
    vel_pitch = 0.0
    last_turn_yaw = None
    last_turn_pitch = None
    use_spring = not (cfg.wrap360_mode or cfg.constant_timing or cfg.turn_speed_deg_s > 2500.0)

    # per-jump rolled variance
    def roll_jump() -> dict:
        nonlocal cycle_dir
        if not cfg.constant_timing:
            cycle_dir = -cycle_dir if rng.random() < 0.80 else cycle_dir
        out_delay = cfg.out_delay_min_t if cfg.constant_timing else rng.randint(cfg.out_delay_min_t, cfg.out_delay_max_t)
        yaw_off = 0.0 if cfg.constant_timing else rng.uniform(-cfg.back_yaw_jitter, cfg.back_yaw_jitter)
        pit_off = 0.0 if cfg.constant_timing else rng.uniform(-cfg.pitch_jitter, cfg.pitch_jitter)
        margin = cfg.uv_margin
        if cfg.flat_lock or cfg.constant_timing:
            u = 0.5
            v = 0.52
        else:
            v = rng.uniform(max(0.20, margin), min(0.90, 1.0 - margin * 0.6))
            tri_half = (0.5 - margin) * (0.45 + 0.55 * v)
            u = clamp(0.5 + rng.uniform(-tri_half, tri_half), margin, 1.0 - margin)
        want_up = False if cfg.flat_lock else (rng.random() < cfg.up_step_prob)
        return {
            "out_delay": out_delay,
            "yaw_off": yaw_off,
            "pit_off": pit_off,
            "u": u,
            "v": v,
            "want_up": want_up,
            "up_used": False,
            "placed_this_air": 0,
            "preland_latched": False,
            "out_peak": 0.0,
            "was_behind": False,
        }

    def roll_land() -> dict:
        gp = cfg.ground_pause_min_t if cfg.constant_timing else rng.randint(cfg.ground_pause_min_t, cfg.ground_pause_max_t)
        return {
            "pause_req": gp,
            "land_yaw": 0.0 if cfg.constant_timing else rng.uniform(-5.5, 5.5),
            "land_pitch": 21.5 if cfg.constant_timing else rng.uniform(16.0, 27.5),
        }

    jstate = roll_jump()
    lstate = roll_land()
    ping_ticks = round(ping_ms / 50.0)

    for tick in range(max_ticks):
        # 1) resolve delayed server confirmations (s23 ghost revert + s08 setback risk at high ping)
        ghost_pos = None
        still_pending = []
        for pb in pending_server_blocks:
            if tick >= pb["confirm_t"]:
                # server rejects if placed while out of server reach or extreme corner uv under lag jitter
                dist = pb["dist"]
                u, v = pb["uv"]
                lag_jitter = rng.uniform(0.0, 0.25 * (ping_ms / 300.0)) if ping_ms > 0 else 0.0
                extreme_uv = (u < 0.07 or u > 0.93 or v < 0.08)
                reject = (dist + lag_jitter > 4.38) or (ping_ms >= 200 and extreme_uv and rng.random() < 0.55)
                if reject:
                    b = pb["b"]
                    world.remove_block(*b)
                    ghost_reverts += 1
                    ghost_pos = list(b)
                    # minor s08 pull back toward last confirmed ground
                    if ping_ms >= 180:
                        ent.vx *= 0.4
                        ent.vz *= 0.4
                else:
                    server_confirmed.add(tuple(pb["b"]))
            else:
                still_pending.append(pb)
        pending_server_blocks = still_pending

        if ent.on_ground:
            air_ticks = 0
            ground_ticks += 1
            # update bridge floor height under player when standing on solid block
            fy = math.floor(ent.y - 0.1)
            if world.is_solid(math.floor(ent.x), fy, math.floor(ent.z)):
                bridge_y = fy
        else:
            ground_ticks = 0
            air_ticks += 1

        # 2) exact free-fall landing predictor against actual highest placed block under z_land (bridge_y or bridge_y-1 fallback)
        sy_p, svy_p, sz_p, svz_p = ent.y, ent.vy, ent.z, max(0.02, ent.vz)
        rem_ticks = 0
        z_land = ent.z
        safe_to_land = False
        for step_k in range(1, 12):
            sy_p += svy_p
            land_top = None
            for test_y in (bridge_y + 1, bridge_y, bridge_y - 1):
                if world.is_solid(0, test_y, math.floor(sz_p + 0.29)) or world.is_solid(0, test_y, math.floor(sz_p - 0.30)):
                    land_top = test_y + 1.0
                    break
            if land_top is not None and sy_p <= land_top + 0.0001:
                rem_ticks = step_k
                z_land = sz_p
                safe_to_land = (jstate["placed_this_air"] >= 1 or ent.z < 1.5)
                break
            elif sy_p <= bridge_y + 1.0001 and rem_ticks == 0:
                rem_ticks = step_k
                z_land = sz_p
            sz_p += svz_p
            svy_p = (svy_p - 0.08) * 0.98
            svz_p *= 0.91
        if rem_ticks == 0:
            rem_ticks = 11

        if not ent.on_ground:
            solid_center_land = world.is_solid(0, bridge_y, math.floor(z_land)) or world.is_solid(0, bridge_y - 1, math.floor(z_land))
            if not safe_to_land:
                jstate["preland_latched"] = False
            elif rem_ticks <= 1 and safe_to_land:
                jstate["preland_latched"] = True
            elif rem_ticks <= 2 and safe_to_land and solid_center_land:
                jstate["preland_latched"] = True
            elif rem_ticks <= 3 and safe_to_land and solid_center_land and (jstate["placed_this_air"] >= 2 or air_ticks >= cfg.preland_ticks_min):
                jstate["preland_latched"] = True
        else:
            jstate["preland_latched"] = False
        landing_soon = (not ent.on_ground) and jstate["preland_latched"]

        # 3) decide target yaw/pitch & rotation speed using continuous cum_yaw (zero +-180 bugs)
        lane_err = ent.x - 0.5
        phase = "RUN"
        slip_fall = (not ent.on_ground) and ent.vy < 0.05 and air_ticks <= 2
        if ent.on_ground or landing_soon:
            center_corr = clamp(-lane_err * 55.0, -24.0, 24.0)
            target_cum_yaw = clamp(lstate["land_yaw"] * 0.35 + center_corr, -26.0, 26.0)
            if cfg.wrap360_mode and not ent.on_ground:
                target_cum_yaw = cum_yaw + cycle_dir * 95.0
            target_yaw = ent.yaw + (target_cum_yaw - cum_yaw)
            target_pitch = lstate["land_pitch"]
            rot_rate = cfg.back_speed_deg_s
            phase = "PRELAND" if not ent.on_ground else "LAND"
        elif air_ticks < jstate["out_delay"] and not slip_fall:
            target_yaw = ent.yaw
            target_pitch = ent.pitch
            rot_rate = cfg.turn_speed_deg_s * 0.35
            phase = "DELAY"
        else:
            is_step_down = (not ent.on_ground and ent.y < bridge_y + 0.995)
            aim_base_y = min(bridge_y - 1, math.floor(ent.y) - 1) if is_step_down else bridge_y
            allow_up = (
                jstate["want_up"]
                and (not jstate["up_used"])
                and (not cfg.flat_lock)
                and (not is_step_down)
                and (jstate["placed_this_air"] >= 1)
                and rem_ticks >= 3
            )
            tgt = find_chain_target(world, ent.x, ent.z, aim_base_y, allow_up, step_down=is_step_down)
            u_raw = clamp(jstate["u"] - clamp(lane_err * 0.15, -0.08, 0.08), cfg.uv_margin, 1.0 - cfg.uv_margin)
            # aim slightly lower than top edge (0.36..0.56) on south faces so ray never clips up corner
            v_aim = jstate["v"] if allow_up else clamp(jstate["v"], 0.36, 0.56)
            out_side = (1.0 if cum_yaw >= 0.0 else -1.0) if abs(cum_yaw) > 55.0 else (1.0 if cycle_dir > 0 else -1.0)
            back_anchor_cum = out_side * clamp(177.0 - cfg.back_yaw_bias * 0.10, 168.0, 180.0) + clamp(jstate["yaw_off"] * 0.28, -6.0, 6.0)
            entry_pitch = clamp(cfg.pitch_base + jstate["pit_off"] * 0.35, 58.0, 71.0)
            # smooth blending factor so spring starts on one rock-steady point and only refines aim past 110 deg
            refine_alpha = clamp((abs(cum_yaw) - 105.0) / 50.0, 0.0, 1.0)
            if tgt is not None:
                bpos, tface, is_up = tgt
                ey = ent.y + ent.eye_height()
                if tface == "south":
                    dz_past = ent.z - (bpos[2] + 1.0)
                    close_blend = clamp(1.0 - max(0.0, dz_past) / 0.55, 0.0, 0.85)
                    u_aim = u_raw * (1.0 - close_blend) + clamp(ent.x - bpos[0], 0.34, 0.66) * close_blend
                    v_eff = v_aim if dz_past > 0.45 else clamp(v_aim, 0.40, 0.54)
                    aim_y, aim_p = compute_face_aim(bpos, tface, u_aim, v_eff, (ent.x, ey, ent.z))
                    aim_cum = back_anchor_cum + clamp(wrap180(aim_y - wrap180(back_anchor_cum)), -22.0, 22.0)
                    # before clearing south edge, hold steady sweep pitch without jumping steeper-then-shallower
                    hold_p = max(entry_pitch, last_turn_pitch if last_turn_pitch is not None else entry_pitch)
                    dz_alpha = clamp((dz_past + 0.06) / 0.20, 0.0, 1.0)
                    max_south_p = 77.2 if ent.vy > -0.22 else 79.2
                    raw_yaw = back_anchor_cum + (aim_cum - back_anchor_cum) * (refine_alpha * dz_alpha)
                    raw_p = entry_pitch + (clamp(aim_p + abs(jstate["pit_off"]) * 0.05, 50.0, max_south_p) * dz_alpha + min(max_south_p, hold_p) * (1.0 - dz_alpha) - entry_pitch) * refine_alpha
                else:
                    aim_y, aim_p = compute_face_aim(bpos, tface, u_raw, v_aim, (ent.x, ey, ent.z))
                    aim_cum = back_anchor_cum + clamp(wrap180(aim_y - wrap180(back_anchor_cum)), -22.0, 22.0)
                    raw_yaw = back_anchor_cum + (aim_cum - back_anchor_cum) * refine_alpha
                    raw_p = entry_pitch + (clamp(aim_p + jstate["pit_off"] * 0.08, 50.0, 79.0) - entry_pitch) * refine_alpha
                if last_turn_yaw is not None and abs(cum_yaw) > 135.0:
                    target_cum_yaw = last_turn_yaw + clamp(raw_yaw - last_turn_yaw, -3.5, 3.5)
                    target_pitch = last_turn_pitch + clamp(raw_p - last_turn_pitch, -3.4, 4.8)
                else:
                    target_cum_yaw = clamp(raw_yaw, -214.0, 214.0)
                    target_pitch = raw_p
                last_turn_yaw = target_cum_yaw
                last_turn_pitch = target_pitch
                target_yaw = ent.yaw + (target_cum_yaw - cum_yaw)
            else:
                target_yaw = ent.yaw + (back_anchor_cum - cum_yaw)
                target_pitch = entry_pitch
            rot_rate = cfg.turn_speed_deg_s
            phase = "TURN"

        prev_yaw = ent.yaw
        if use_spring:
            # feed target directly into critically damped 2nd-order spring (c1 smooth, zero subtick white noise)
            raw_ty = cum_yaw + (target_yaw - ent.yaw)
            base_omega = clamp(38.0 + (rot_rate - 1050.0) * 0.035, 36.0, 56.0)
            omega = min(66.0, base_omega * 1.32) if phase in ("PRELAND", "LAND") else base_omega
            rate_cap = rot_rate * (1.20 if phase in ("PRELAND", "LAND") else 1.05)
            new_cum_yaw, new_pitch, vel_yaw, vel_pitch, tick_dyaw, tick_dpitch, peak_deg_s = simulate_spring_rotation(
                cum_yaw,
                ent.pitch,
                vel_yaw,
                vel_pitch,
                raw_ty,
                target_pitch,
                rate_cap,
                omega,
                cfg.mouse_sens,
                subticks=4,
                wrap_target=False,
            )
        else:
            new_cum_yaw, new_pitch, tick_dyaw, tick_dpitch, peak_deg_s = simulate_subtick_rotation(
                cum_yaw,
                ent.pitch,
                cum_yaw + (target_yaw - ent.yaw),
                target_pitch,
                rot_rate,
                cfg.curve_ease,
                cfg.mouse_sens,
                rng,
                subticks=3,
                jitter_amp=0.0 if cfg.constant_timing else cfg.aim_jitter,
                wrap_target=False,
            )
        cum_yaw = new_cum_yaw
        ent.yaw = wrap180(new_cum_yaw)
        ent.pitch = new_pitch
        frame_peaks.append(peak_deg_s)

        if abs(cum_yaw) > 135.0:
            jstate["was_behind"] = True
        if abs(cum_yaw) > 235.0:
            wrap360_count += 1

        # 4) raycast & try placing block while airborne before pre-land unwind
        ray = world.raycast(ent.pos(), ent.eye_height(), ent.yaw, ent.pitch, reach=4.5)
        placed_info = None
        if (not ent.on_ground) and (air_ticks >= max(2, jstate["out_delay"] + 1) or slip_fall) and not landing_soon:
            if ray and ray["t"] == "BLK":
                ru, rv = ray["uv"]
                if ray["d"] > cfg.place_reach_cap or ru < 0.09 or ru > 0.91 or rv < 0.10:
                    reach_misses += 1
                else:
                    bx, by, bz = ray["p"]
                    f = ray["f"]
                    nx, ny, nz = {"north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0), "up": (0, 1, 0), "down": (0, -1, 0)}[f]
                    nb = (bx + nx, by + ny, bz + nz)
                    in_body = (
                        abs((nb[0] + 0.5) - ent.x) < 0.78
                        and abs((nb[2] + 0.5) - ent.z) < 0.78
                        and (nb[1] >= math.floor(ent.y) and nb[1] <= math.floor(ent.y + 1.8))
                    )
                    safe_x = (nb[0] == 0)
                    # allow extending bridge_y - 1 catch blocks too when stepping down cleanly from an up step
                    up_cap = bridge_y + (0 if jstate["up_used"] else 1)
                    safe_y = (bridge_y - 1 <= nb[1] <= up_cap)
                    up_ok = (f != "up") or ((not jstate["up_used"]) and nb[1] <= bridge_y + 1 and rem_ticks >= 3 and (not slip_fall) and ent.y >= bridge_y + 0.995 and ent.z <= bz + 1.40)
                    safe_face = f != "down" and up_ok
                    if (not in_body) and safe_x and safe_y and safe_face and not world.is_solid(*nb):
                        is_up = (nb[1] > bridge_y) or (f == "up")
                        if not (cfg.flat_lock and nb[1] > 69):
                            kind = "up" if is_up else "fwd"
                            if world.place_block(*nb, kind=kind):
                                if nb[1] > bridge_y:
                                    bridge_y = nb[1]
                                if is_up:
                                    jstate["up_used"] = True
                                p_rec = {
                                    "b": list(nb),
                                    "face": f,
                                    "uv": [round(ray["uv"][0], 3), round(ray["uv"][1], 3)],
                                    "dist": round(ray["d"], 3),
                                    "up": is_up,
                                }
                                placed_info = p_rec
                                placements.append(p_rec)
                                jstate["placed_this_air"] += 1
                                phase = "PLACE"
                                if ping_ticks > 0:
                                    pending_server_blocks.append({
                                        "confirm_t": tick + ping_ticks,
                                        "b": nb,
                                        "dist": ray["d"],
                                        "uv": ray["uv"],
                                    })
                                else:
                                    server_confirmed.add(nb)

                                if not (cfg.flat_lock or cfg.constant_timing):
                                    # gentle monotonic drift instead of sudden mid-air uv teleports (prevents head jitter!)
                                    m = cfg.uv_margin
                                    jstate["v"] = clamp(jstate["v"] + 0.03, m, 0.86)
                                    jstate["u"] = clamp(jstate["u"] + (0.04 if cycle_dir > 0 else -0.04), m, 1.0 - m)

        # 5) compute wasd + sprint + sneak + jump from physical direction toward +z (0 deg lane)
        yaw_err = abs(wrap180(ent.yaw))
        desired_x_world = clamp(-lane_err * 2.4, -0.85, 0.85)
        desired_z_world = 1.0
        # project world vector (desired_x_world, desired_z_world) into player's current yaw frame
        yr = math.radians(ent.yaw)
        sy, cy = math.sin(yr), math.cos(yr)
        raw_fwd = desired_z_world * cy - desired_x_world * sy
        raw_str = desired_x_world * cy + desired_z_world * sy
        in_fwd, in_str = snap_wasd(raw_fwd, raw_str)

        sneak_now = False
        jump_now = False
        if ent.on_ground:
            look_edge = max(cfg.jump_edge_thresh, abs(ent.vz) * 1.35)
            look_tight = max(0.24, abs(ent.vz) * 1.55)
            ahead_edge_air = not world.is_solid(math.floor(ent.x), bridge_y, math.floor(ent.z + look_edge))
            tight_edge_air = not world.is_solid(math.floor(ent.x), bridge_y, math.floor(ent.z + look_tight))
            if cfg.sneak_ticks_on_land > 0 and ground_ticks <= cfg.sneak_ticks_on_land:
                sneak_now = True
            if (ground_ticks > lstate["pause_req"] or ahead_edge_air) and yaw_err <= cfg.jump_yaw_gate and not sneak_now:
                jump_now = True
            elif tight_edge_air and yaw_err <= 88.0:
                jump_now = True
            elif cfg.sneak_ticks_on_land > 0 and ahead_edge_air and ground_ticks <= cfg.sneak_ticks_on_land:
                sneak_now = True
            if tight_edge_air and (not jump_now) and yaw_err > 88.0:
                # pure physical wasd counter-tap while finishing turn (no synthetic velocity edit)
                in_fwd, in_str = snap_wasd(-1.0 * cy - desired_x_world * sy, desired_x_world * cy + (-1.0) * sy)

        sprint_now = (not sneak_now) and (yaw_err < 78.0 or not ent.on_ground)

        if jump_now and ent.on_ground:
            turn_delays_seen.append(jstate["out_delay"])
            land_pauses_seen.append(ground_ticks)
            cycle_jump_speeds.append(ent.h_speed())

        # record tick frame before stepping to next state (matching client tracerecorder order)
        frames.append({
            "t": tick,
            "pos": [round(ent.x, 4), round(ent.y, 4), round(ent.z, 4)],
            "v": [round(ent.vx, 4), round(ent.vy, 4), round(ent.vz, 4)],
            "spd": round(ent.h_speed(), 4),
            "rot": [round(ent.yaw, 2), round(ent.pitch, 2)],
            "dYaw": round(tick_dyaw, 2),
            "gnd": 1 if ent.on_ground else 0,
            "spr": 1 if sprint_now else 0,
            "snk": 1 if sneak_now else 0,
            "in": [int(in_fwd), int(in_str), 1 if jump_now else 0],
            "phase": phase,
            "ray": {
                "hit": [round(v, 3) for v in ray["h"]],
                "p": ray["p"],
                "f": ray["f"],
                "d": round(ray["d"], 2),
                "uv": [round(v, 3) for v in ray["uv"]],
            } if ray else None,
            "placed": placed_info,
            "ghost": ghost_pos,
        })

        prev_gnd = ent.on_ground
        step_player_tick(ent, world, in_fwd, in_str, jump_now, sprint_now, sneak_now)
        if prev_gnd and not ent.on_ground:
            if abs(wrap180(ent.yaw)) < 95.0:
                cum_yaw = wrap180(ent.yaw)
            last_turn_yaw = None
            last_turn_pitch = None
            jstate = roll_jump()
        elif (not prev_gnd) and ent.on_ground:
            lstate = roll_land()

        if ent.y < bridge_y - 2.2:
            fell = True
            break

    audit = audit_simulation_run(
        frames=frames,
        placements=placements,
        frame_peaks_deg_s=frame_peaks,
        turn_delays_ticks=turn_delays_seen,
        land_pauses_ticks=land_pauses_seen,
        cycle_jump_speeds=cycle_jump_speeds,
        reach_misses=reach_misses,
        ghost_reverts=ghost_reverts,
        fell=fell,
        wrap360_count=wrap360_count,
    )
    audit["id"] = f"{cfg.name}_p{ping_ms}"
    audit["name"] = cfg.name
    audit["tagline"] = cfg.tagline
    audit["style_badge"] = cfg.archetype
    audit["ping_ms"] = ping_ms
    audit["source"] = f"sim ({cfg.archetype} @ {ping_ms}ms)"

    return {
        "group": cfg.archetype,
        "archetype": cfg.archetype,
        "summary": audit,
        "config": asdict(cfg),
        "frames": frames,
    }


def generate_candidate_pool(rng_seed: int = 42) -> List[PolicyConfig]:
    # builds diverse aesthetic archetypes + counter-example baselines for large-scale sweep
    rng = random.Random(rng_seed)
    pool: List[PolicyConfig] = []

    archetypes = [
        ("Silky Flow", "Buttery ease-in/out curve, early turn, zero pause, smooth stairs",
         dict(turn=(1260, 1380), back=(1300, 1410), ease=(0.45, 0.58), delay=(0, 1), pause=(0, 1), up=(0.24, 0.36), pit=(60, 67), by=(4, 12), uv=(0.17, 0.24), reach=(3.94, 4.08), vy=(-0.15, -0.04), gate=(24, 36))),
        ("Delayed Whip", "Classic forward-hop silhouette, crisp 50-90ms wait then whip",
         dict(turn=(1330, 1420), back=(1340, 1420), ease=(0.34, 0.48), delay=(1, 2), pause=(0, 1), up=(0.24, 0.38), pit=(62, 70), by=(6, 14), uv=(0.17, 0.23), reach=(3.94, 4.08), vy=(-0.14, -0.03), gate=(28, 40))),
        ("Oliver Wave", "High-climb organic wave inspired by real 44%-up human runs",
         dict(turn=(1300, 1410), back=(1330, 1420), ease=(0.36, 0.52), delay=(1, 2), pause=(0, 1), up=(0.36, 0.52), pit=(63, 72), by=(6, 14), uv=(0.17, 0.23), reach=(3.94, 4.08), vy=(-0.14, -0.03), gate=(28, 40))),
        ("Glance Low-FOV", "Subtle oblique camera angle with natural diagonal strafe",
         dict(turn=(1260, 1390), back=(1300, 1410), ease=(0.42, 0.56), delay=(1, 2), pause=(0, 1), up=(0.22, 0.35), pit=(58, 66), by=(12, 20), uv=(0.17, 0.24), reach=(3.94, 4.06), vy=(-0.14, -0.03), gate=(26, 38))),
        ("Latency Tank", "Ultra-safe 300ms ping shield: tight reach & centered safe UV",
         dict(turn=(1280, 1400), back=(1320, 1420), ease=(0.38, 0.52), delay=(1, 2), pause=(1, 2), up=(0.22, 0.34), pit=(61, 69), by=(4, 11), uv=(0.21, 0.27), reach=(3.88, 4.02), vy=(-0.12, -0.02), gate=(24, 34))),
    ]

    idx = 0
    for arch_name, tagline, sp in archetypes:
        for k in range(52):
            idx += 1
            pool.append(PolicyConfig(
                name=f"{arch_name.split()[0].lower()}_{idx:03d}",
                archetype=arch_name,
                tagline=tagline,
                turn_speed_deg_s=round(rng.uniform(*sp["turn"]), 1),
                back_speed_deg_s=round(rng.uniform(*sp["back"]), 1),
                curve_ease=round(rng.uniform(*sp["ease"]), 2),
                out_delay_min_t=sp["delay"][0],
                out_delay_max_t=sp["delay"][1],
                ground_pause_min_t=sp["pause"][0],
                ground_pause_max_t=sp["pause"][1],
                up_step_prob=round(rng.uniform(*sp["up"]), 3),
                pitch_base=round(rng.uniform(*sp["pit"]), 1),
                pitch_jitter=round(rng.uniform(4.5, 9.5), 1),
                back_yaw_bias=round(rng.uniform(*sp["by"]), 1),
                back_yaw_jitter=round(rng.uniform(7.0, 14.0), 1),
                uv_margin=round(rng.uniform(*sp["uv"]), 3),
                place_reach_cap=round(rng.uniform(*sp["reach"]), 2),
                preland_vy=round(rng.uniform(*sp["vy"]), 3),
                preland_ticks_min=rng.choice([5, 6, 7]),
                jump_yaw_gate=round(rng.uniform(*sp["gate"]), 1),
                jump_edge_thresh=round(rng.uniform(0.14, 0.24), 2),
                sneak_ticks_on_land=0,
                aim_jitter=round(rng.uniform(0.06, 0.14), 3),
                seed_base=1000 + idx * 17,
            ))

    return pool


def get_bad_counterexamples() -> List[PolicyConfig]:
    # bad behavior references so oliver can visually compare why flags/falls happen
    return [
        PolicyConfig(
            name="bad_sneak_stall",
            archetype="Anti-Patterns",
            tagline="Old Sneak-Brake: pauses on ground, loses all momentum",
            turn_speed_deg_s=1350.0,
            back_speed_deg_s=1250.0,
            curve_ease=0.5,
            out_delay_min_t=1,
            out_delay_max_t=2,
            ground_pause_min_t=3,
            ground_pause_max_t=4,
            up_step_prob=0.22,
            pitch_base=62.0,
            pitch_jitter=6.0,
            back_yaw_bias=10.0,
            back_yaw_jitter=8.0,
            uv_margin=0.18,
            place_reach_cap=4.1,
            preland_vy=-0.35,
            preland_ticks_min=9,
            jump_yaw_gate=12.0,
            jump_edge_thresh=0.20,
            sneak_ticks_on_land=4,
            seed_base=9001,
        ),
        PolicyConfig(
            name="bad_flat_macro",
            archetype="Anti-Patterns",
            tagline="Flat Pixel-Perfect Macro: zero climb, zero UV variance",
            turn_speed_deg_s=1500.0,
            back_speed_deg_s=1500.0,
            curve_ease=0.45,
            out_delay_min_t=1,
            out_delay_max_t=1,
            ground_pause_min_t=1,
            ground_pause_max_t=1,
            up_step_prob=0.0,
            pitch_base=58.0,
            pitch_jitter=0.0,
            back_yaw_bias=0.0,
            back_yaw_jitter=0.0,
            uv_margin=0.45,
            place_reach_cap=4.15,
            preland_vy=-0.18,
            preland_ticks_min=8,
            jump_yaw_gate=24.0,
            jump_edge_thresh=0.18,
            sneak_ticks_on_land=0,
            flat_lock=True,
            constant_timing=True,
            seed_base=9002,
        ),
        PolicyConfig(
            name="bad_blatant_snap",
            archetype="Anti-Patterns",
            tagline="Blatant 4800 deg/s Whip: fast but instant Vulcan flag",
            turn_speed_deg_s=4600.0,
            back_speed_deg_s=4200.0,
            curve_ease=0.20,
            out_delay_min_t=1,
            out_delay_max_t=2,
            ground_pause_min_t=0,
            ground_pause_max_t=0,
            up_step_prob=0.30,
            pitch_base=68.0,
            pitch_jitter=8.0,
            back_yaw_bias=16.0,
            back_yaw_jitter=10.0,
            uv_margin=0.16,
            place_reach_cap=4.30,
            preland_vy=-0.26,
            preland_ticks_min=9,
            jump_yaw_gate=55.0,
            jump_edge_thresh=0.16,
            sneak_ticks_on_land=0,
            seed_base=9003,
        ),
        PolicyConfig(
            name="bad_360_spin",
            archetype="Anti-Patterns",
            tagline="360 Spin Bug: turns full circle on land & falls off",
            turn_speed_deg_s=1450.0,
            back_speed_deg_s=1450.0,
            curve_ease=0.45,
            out_delay_min_t=1,
            out_delay_max_t=1,
            ground_pause_min_t=0,
            ground_pause_max_t=1,
            up_step_prob=0.25,
            pitch_base=62.0,
            pitch_jitter=6.0,
            back_yaw_bias=14.0,
            back_yaw_jitter=8.0,
            uv_margin=0.16,
            place_reach_cap=4.20,
            preland_vy=-0.22,
            preland_ticks_min=8,
            jump_yaw_gate=30.0,
            jump_edge_thresh=0.18,
            sneak_ticks_on_land=0,
            wrap360_mode=True,
            seed_base=9004,
        ),
    ]
