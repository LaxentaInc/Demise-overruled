import math
import random
from dataclasses import dataclass
from typing import Dict, List, Optional, Tuple


# exact minecraft 1.8.9 tick constants matching entitylivingbase and entityplayersp
GRAVITY = 0.08
AIR_DRAG = 0.98
GROUND_SLIP = 0.6 * 0.91  # 0.546 on standard solid blocks
JUMP_VY = 0.42
EYE_STANDING = 1.62
EYE_SNEAKING = 1.54
HALF_WIDTH = 0.3
PLAYER_HEIGHT = 1.8
BLOCK_REACH = 4.5

FACES = {
    "down": (0, -1, 0),
    "up": (0, 1, 0),
    "north": (0, 0, -1),
    "south": (0, 0, 1),
    "west": (-1, 0, 0),
    "east": (1, 0, 0),
}


def wrap180(deg: float) -> float:
    return ((deg + 180.0) % 360.0) - 180.0


def clamp(val: float, lo: float, hi: float) -> float:
    return lo if val < lo else (hi if val > hi else val)


def gcd_step_deg(mouse_sens: float = 1.0) -> float:
    f = mouse_sens * 0.6 + 0.2
    return (f * f * f) * 8.0 * 0.15


def quantize_gcd(dyaw: float, dpitch: float, mouse_sens: float = 1.0) -> Tuple[float, float, int, int]:
    # reproduces entity.setangles + mouse sensitivity truncation in 1.8.9
    step = gcd_step_deg(mouse_sens)
    cy = int(round(dyaw / step))
    cp = int(round(dpitch / step))
    return cy * step, cp * step, cy, cp


def look_vec(yaw: float, pitch: float) -> Tuple[float, float, float]:
    yr = math.radians(yaw)
    pr = math.radians(pitch)
    cp = math.cos(pr)
    return (-math.sin(yr) * cp, -math.sin(pr), math.cos(yr) * cp)


class McWorld:
    # voxel grid simulating real placed blocks, starting bridge platform, and pending lag queue

    def __init__(self, start_len: int = 8, base_y: int = 69):
        self.base_y = base_y
        self.blocks: Dict[Tuple[int, int, int], str] = {}
        for z in range(-start_len + 1, 1):
            for x in range(-1, 2):
                self.blocks[(x, base_y, z)] = "init"
        self.client_placed: List[dict] = []
        self.ghost_events: List[dict] = []

    def is_solid(self, bx: int, by: int, bz: int) -> bool:
        return (bx, by, bz) in self.blocks

    def place_block(self, bx: int, by: int, bz: int, kind: str = "fwd") -> bool:
        k = (bx, by, bz)
        if k in self.blocks:
            return False
        self.blocks[k] = kind
        return True

    def remove_block(self, bx: int, by: int, bz: int) -> bool:
        return self.blocks.pop((bx, by, bz), None) is not None

    def colliding_aabbs(self, x0: float, y0: float, z0: float, x1: float, y1: float, z1: float) -> List[Tuple[int, int, int]]:
        hits = []
        ix0, ix1 = math.floor(x0), math.floor(x1 - 1e-9)
        iy0, iy1 = math.floor(y0), math.floor(y1 - 1e-9)
        iz0, iz1 = math.floor(z0), math.floor(z1 - 1e-9)
        for bx in range(ix0, ix1 + 1):
            for by in range(iy0, iy1 + 1):
                for bz in range(iz0, iz1 + 1):
                    if (bx, by, bz) in self.blocks:
                        hits.append((bx, by, bz))
        return hits

    def raycast(self, pos: Tuple[float, float, float], eye_h: float, yaw: float, pitch: float, reach: float = BLOCK_REACH) -> Optional[dict]:
        # slab-based intersection across candidate solid voxels within reach
        ox, oy, oz = pos[0], pos[1] + eye_h, pos[2]
        dx, dy, dz = look_vec(yaw, pitch)
        ex, ey, ez = ox + dx * reach, oy + dy * reach, oz + dz * reach

        bx0, bx1 = math.floor(min(ox, ex)) - 1, math.floor(max(ox, ex)) + 1
        by0, by1 = math.floor(min(oy, ey)) - 1, math.floor(max(oy, ey)) + 1
        bz0, bz1 = math.floor(min(oz, ez)) - 1, math.floor(max(oz, ez)) + 1

        best_t = 1e9
        best_hit = None
        for (bx, by, bz) in self.blocks:
            if not (bx0 <= bx <= bx1 and by0 <= by <= by1 and bz0 <= bz <= bz1):
                continue
            tmin, tmax = -1e9, 1e9
            hit_face = None
            for axis, origin, d, bmin in (
                (0, ox, dx, bx),
                (1, oy, dy, by),
                (2, oz, dz, bz),
            ):
                bmax = bmin + 1.0
                if abs(d) < 1e-12:
                    if origin < bmin or origin > bmax:
                        tmin = 1e9
                        break
                else:
                    t1 = (bmin - origin) / d
                    t2 = (bmax - origin) / d
                    if t1 <= t2:
                        f_near = ("west", "down", "north")[axis]
                        near, far = t1, t2
                    else:
                        f_near = ("east", "up", "south")[axis]
                        near, far = t2, t1
                    if near > tmin:
                        tmin = near
                        hit_face = f_near
                    if far < tmax:
                        tmax = far
            if 0.0 <= tmin <= reach and tmin <= tmax and tmin < best_t and hit_face is not None:
                best_t = tmin
                hx, hy, hz = ox + dx * tmin, oy + dy * tmin, oz + dz * tmin
                if hit_face in ("north", "south"):
                    u, v = clamp(hx - bx, 0.0, 1.0), clamp(hy - by, 0.0, 1.0)
                elif hit_face in ("west", "east"):
                    u, v = clamp(hz - bz, 0.0, 1.0), clamp(hy - by, 0.0, 1.0)
                else:
                    u, v = clamp(hx - bx, 0.0, 1.0), clamp(hz - bz, 0.0, 1.0)
                best_hit = {
                    "t": "BLK",
                    "p": [bx, by, bz],
                    "f": hit_face,
                    "h": [hx, hy, hz],
                    "uv": [u, v],
                    "d": tmin,
                }
        return best_hit


@dataclass
class SimEntity:
    x: float = 0.5
    y: float = 70.0
    z: float = 0.0
    vx: float = 0.0
    vy: float = -0.0784
    vz: float = 0.0
    yaw: float = 0.0
    pitch: float = 20.0
    on_ground: bool = True
    sneaking: bool = False
    sprinting: bool = True

    def pos(self) -> Tuple[float, float, float]:
        return (self.x, self.y, self.z)

    def eye_height(self) -> float:
        return EYE_SNEAKING if self.sneaking else EYE_STANDING

    def h_speed(self) -> float:
        return math.hypot(self.vx, self.vz)


def move_entity_with_safewalk(ent: SimEntity, world: McWorld, mx: float, my: float, mz: float) -> None:
    # mimics entity.moveentity including sneaking edge safewalk (-1.0d offset check)
    if ent.on_ground and ent.sneaking:
        step = 0.05
        while mx != 0.0 and not world.colliding_aabbs(
            ent.x + mx - HALF_WIDTH, ent.y - 1.0, ent.z - HALF_WIDTH,
            ent.x + mx + HALF_WIDTH, ent.y, ent.z + HALF_WIDTH,
        ):
            if abs(mx) < step:
                mx = 0.0
            else:
                mx += -step if mx > 0.0 else step
        while mz != 0.0 and not world.colliding_aabbs(
            ent.x - HALF_WIDTH, ent.y - 1.0, ent.z + mz - HALF_WIDTH,
            ent.x + HALF_WIDTH, ent.y, ent.z + mz + HALF_WIDTH,
        ):
            if abs(mz) < step:
                mz = 0.0
            else:
                mz += -step if mz > 0.0 else step
        while mx != 0.0 and mz != 0.0 and not world.colliding_aabbs(
            ent.x + mx - HALF_WIDTH, ent.y - 1.0, ent.z + mz - HALF_WIDTH,
            ent.x + mx + HALF_WIDTH, ent.y, ent.z + mz + HALF_WIDTH,
        ):
            mx = 0.0 if abs(mx) < step else (mx - step if mx > 0.0 else mx + step)
            mz = 0.0 if abs(mz) < step else (mz - step if mz > 0.0 else mz + step)

    orig_my = my
    # y collision
    y0, y1 = min(ent.y, ent.y + my), max(ent.y + PLAYER_HEIGHT, ent.y + PLAYER_HEIGHT + my)
    for (bx, by, bz) in world.colliding_aabbs(
        ent.x - HALF_WIDTH, y0, ent.z - HALF_WIDTH,
        ent.x + HALF_WIDTH, y1, ent.z + HALF_WIDTH,
    ):
        if my > 0.0 and ent.y + PLAYER_HEIGHT <= by + 1e-6:
            my = min(my, by - (ent.y + PLAYER_HEIGHT))
        elif my < 0.0 and ent.y >= by + 1.0 - 1e-6:
            my = max(my, (by + 1.0) - ent.y)
    ent.y += my

    # x collision
    x0, x1 = min(ent.x - HALF_WIDTH, ent.x - HALF_WIDTH + mx), max(ent.x + HALF_WIDTH, ent.x + HALF_WIDTH + mx)
    for (bx, by, bz) in world.colliding_aabbs(x0, ent.y + 1e-6, ent.z - HALF_WIDTH, x1, ent.y + PLAYER_HEIGHT - 1e-6, ent.z + HALF_WIDTH):
        if mx > 0.0 and ent.x + HALF_WIDTH <= bx + 1e-6:
            mx = min(mx, bx - (ent.x + HALF_WIDTH))
        elif mx < 0.0 and ent.x - HALF_WIDTH >= bx + 1.0 - 1e-6:
            mx = max(mx, (bx + 1.0) - (ent.x - HALF_WIDTH))
    ent.x += mx

    # z collision
    z0, z1 = min(ent.z - HALF_WIDTH, ent.z - HALF_WIDTH + mz), max(ent.z + HALF_WIDTH, ent.z + HALF_WIDTH + mz)
    for (bx, by, bz) in world.colliding_aabbs(ent.x - HALF_WIDTH, ent.y + 1e-6, z0, ent.x + HALF_WIDTH, ent.y + PLAYER_HEIGHT - 1e-6, z1):
        if mz > 0.0 and ent.z + HALF_WIDTH <= bz + 1e-6:
            mz = min(mz, bz - (ent.z + HALF_WIDTH))
        elif mz < 0.0 and ent.z - HALF_WIDTH >= bz + 1.0 - 1e-6:
            mz = max(mz, (bz + 1.0) - (ent.z - HALF_WIDTH))
    ent.z += mz

    ent.on_ground = (orig_my != my and orig_my < 0.0)
    if orig_my != my:
        ent.vy = 0.0


def step_player_tick(
    ent: SimEntity,
    world: McWorld,
    forward: float,
    strafe: float,
    jump: bool,
    sprint: bool,
    sneak: bool,
) -> None:
    # matches 1.8.9 movementinput + entityplayersp.onlivingupdate + moveentitywithheading
    ent.sneaking = sneak
    ent.sprinting = sprint and not sneak

    fwd_in = forward * (0.3 if sneak else 1.0)
    str_in = strafe * (0.3 if sneak else 1.0)

    if abs(ent.vx) < 0.005:
        ent.vx = 0.0
    if abs(ent.vy) < 0.005:
        ent.vy = 0.0
    if abs(ent.vz) < 0.005:
        ent.vz = 0.0

    # snapshot initial on_ground so jump ticks still apply ground slipperiness (0.546) like 1.8.9 moveentitywithheading
    ground_at_start = ent.on_ground

    if jump and ground_at_start:
        ent.vy = JUMP_VY
        if ent.sprinting:
            yr = math.radians(ent.yaw)
            ent.vx -= math.sin(yr) * 0.2
            ent.vz += math.cos(yr) * 0.2

    fwd_m = fwd_in * 0.98
    str_m = str_in * 0.98

    if ground_at_start:
        slip = GROUND_SLIP
        move_speed = 0.1 * (1.3 if ent.sprinting else 1.0)
        accel = move_speed * (0.16277136 / (slip * slip * slip))
    else:
        slip = 0.91
        accel = 0.026 if ent.sprinting else 0.02

    dist_sq = str_m * str_m + fwd_m * fwd_m
    if dist_sq >= 1e-4:
        dist = math.sqrt(dist_sq)
        if dist < 1.0:
            dist = 1.0
        scale = accel / dist
        fs = str_m * scale
        ff = fwd_m * scale
        yr = math.radians(ent.yaw)
        sy = math.sin(yr)
        cy = math.cos(yr)
        # strafe in mc: +strafe moves left (+cos yaw in x, +sin yaw in z)
        ent.vx += fs * cy - ff * sy
        ent.vz += ff * cy + fs * sy

    move_entity_with_safewalk(ent, world, ent.vx, ent.vy, ent.vz)

    # vertical drag and gravity
    ent.vy -= GRAVITY
    ent.vy *= AIR_DRAG
    ent.vx *= slip
    ent.vz *= slip


def simulate_spring_rotation(
    cur_yaw: float,
    cur_pitch: float,
    vel_yaw: float,
    vel_pitch: float,
    target_yaw: float,
    target_pitch: float,
    max_rate_deg_s: float,
    omega: float,
    mouse_sens: float,
    subticks: int = 4,
    wrap_target: bool = False,
) -> Tuple[float, float, float, float, float, float, float]:
    # critically damped 2nd-order spring rotation for c1-smooth human camera motion quantized to gcd
    dt = 0.05 / subticks
    start_yaw = cur_yaw
    start_pitch = cur_pitch
    peak_deg_s = 0.0
    damping = 2.0 * omega

    for _ in range(subticks):
        ey = wrap180(target_yaw - cur_yaw) if wrap_target else (target_yaw - cur_yaw)
        ep = target_pitch - cur_pitch
        ay = (omega * omega) * ey - damping * vel_yaw
        ap = (omega * omega) * ep - damping * vel_pitch
        vel_yaw += ay * dt
        vel_pitch += ap * dt
        spd = math.hypot(vel_yaw, vel_pitch)
        if spd > max_rate_deg_s and spd > 1e-6:
            scale = max_rate_deg_s / spd
            vel_yaw *= scale
            vel_pitch *= scale
        step_y = vel_yaw * dt
        step_p = vel_pitch * dt
        # stop micro-creep right near target
        if abs(ey) < 0.15 and abs(vel_yaw) < 12.0:
            step_y = 0.0
            vel_yaw *= 0.2
        if abs(ep) < 0.15 and abs(vel_pitch) < 12.0:
            step_p = 0.0
            vel_pitch *= 0.2
        qy, qp, _, _ = quantize_gcd(step_y, step_p, mouse_sens)
        cur_yaw += qy
        cur_pitch = clamp(cur_pitch + qp, -89.9, 89.9)
        inst_deg_s = math.hypot(qy, qp) / dt
        if inst_deg_s > peak_deg_s:
            peak_deg_s = inst_deg_s

    return cur_yaw, cur_pitch, vel_yaw, vel_pitch, (cur_yaw - start_yaw), (cur_pitch - start_pitch), peak_deg_s


def simulate_subtick_rotation(
    cur_yaw: float,
    cur_pitch: float,
    target_yaw: float,
    target_pitch: float,
    rate_deg_s: float,
    curve_ease: float,
    mouse_sens: float,
    rng: random.Random,
    subticks: int = 3,
    jitter_amp: float = 0.08,
    wrap_target: bool = True,
) -> Tuple[float, float, float, float, float]:
    # splits one 50ms tick into render frames matching onrender3d gcd mouse stepping
    dt = 0.05 / subticks
    start_yaw = cur_yaw
    start_pitch = cur_pitch
    peak_deg_s = 0.0

    for _ in range(subticks):
        dy = wrap180(target_yaw - cur_yaw) if wrap_target else (target_yaw - cur_yaw)
        dp = target_pitch - cur_pitch
        diff = math.hypot(dy, dp)
        if diff < 0.05:
            continue
        ease_y = clamp((abs(dy) / 45.0) ** curve_ease, 0.25, 1.04)
        ease_p = clamp((diff / 30.0) ** (curve_ease * 0.7), 0.58, 1.04)
        noise = 1.0 + rng.uniform(-jitter_amp, jitter_amp)
        max_step_y = rate_deg_s * ease_y * noise * dt
        max_step_p = rate_deg_s * ease_p * noise * dt
        step_y = clamp(dy, -max_step_y, max_step_y)
        step_p = clamp(dp, -max_step_p, max_step_p)
        # clamp vector magnitude so diagonal yaw+pitch never exceeds rate_deg_s * 1.06
        vec = math.hypot(step_y, step_p)
        cap = rate_deg_s * 1.04 * dt
        if vec > cap and vec > 1e-6:
            step_y *= cap / vec
            step_p *= cap / vec
        qy, qp, _, _ = quantize_gcd(step_y, step_p, mouse_sens)
        cur_yaw = cur_yaw + qy
        cur_pitch = clamp(cur_pitch + qp, -89.9, 89.9)
        inst_deg_s = math.hypot(qy, qp) / dt
        if inst_deg_s > peak_deg_s:
            peak_deg_s = inst_deg_s

    return cur_yaw, cur_pitch, (cur_yaw - start_yaw), cur_pitch - start_pitch, peak_deg_s
