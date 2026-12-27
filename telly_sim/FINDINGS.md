# TellyBridge Simulation Findings & Optimization Log

Persistent technical findings derived from recorded traces (`session_2026-12-26_2204_swordrip_300ms` + `session_2026-12-26_blatant_human_smooth`) and exact MC 1.8.9 simulation sweeps.

---

## 1. Empirical Telemetry Baselines (Real Recordings)

| Profile | Cycles (Active) | Upward Climb Ratio (`up/blk`) | Avg Jump Speed (`blk/t`) | Turn-Out Delay (`ms`) | Turn-Out Peak (`deg/s`) | Return Peak (`deg/s`) | Sneak Cycles | Notes |
|---|---|---|---|---|---|---|---|---|
| **HUMAN** (real telly) | 52 | **44.2%** (`48/52` climbed) | 0.15-0.31 (`6.37 m/s` fast course) | 5 - 95 ms | 517 - 1701 (med `1155`) | 1659 - 2370 | **0** | Natural `up`+`south` mix (`80 up`, `96 south`), zero sneak, dynamic pitch `60-75 deg` |
| **BLATANT** | 19 | **29.9%** (`18/19` climbed) | 0.26 - 0.31 (`5.5 m/s`) | 57 - 87 ms | 4455 - 6082 (flagged) | 1915 - 2400 | **0** | Fast because zero ground pause (`W+J` instant hop), but extreme rot snaps trigger Vulcan |
| **SMOOTH** (reverted) | 61 | **23.8%** (`45/61` climbed) | 0.19 - 0.26 (`3.6 m/s`) | 22 - 30 ms | 1234 - 1533 (med `1252`) | 1165 - 1271 | **87/115** | Sneaks 4 ticks on every landing (`0.23 -> 0.02 blk/t`), kills momentum & looks robotic |

### Anti-Cheat Signature Findings (Vulcan + Cloud Heuristics, No ML)
1. Sword.RIP ban causes logged in `2204_swordrip_300ms`:
   - Constant pause period (`pMs = 197..203ms`) and near-constant jump speed (`0.195..0.198`).
   - Pitch flatline (`55.3 deg` clamp during bridging).
   - `C0B START_SNEAKING / STOP_SPRINTING` spam every landing.
   - Frame snap spikes (`> 2200 deg/s` or `> 72 deg/tick` or `> 120 deg` 1-tick landing return snaps like Blatant's `5000+ deg/s`).
2. `300ms` ping failure mode (`ghost_block` + `S08`):
   - Placing when eye-to-hit distance approaches limit (`> 4.20` with latency jitter) or grazing extreme face corners (`u < 0.07` / `u > 0.93` / `v < 0.08`) fails server ray validation -> `S23` ghost revert + `S08` velocity reset -> void fall.

---

## 2. MC 1.8.9 Physics & Failure Root Causes Discovered in Simulator

1. **Jump Tick Friction Rule (`0.546` vs `0.91`):**
   - `EntityLivingBase.onLivingUpdate()` calls `jump()` (which adds `+0.42` `vy` + `0.2` sprint boost WITHOUT clearing `onGround` first), and THEN `moveEntityWithHeading()` applies `ground_slip = 0.546` at the end of the jump tick. Reproducing this exact order matched real trace speeds (`0.262 -> 0.30532 blk/tick`) to 4 decimals.
2. **Pre-Land Unwind + Trailing-Edge (`-0.30` AABB) Prediction:**
   - Unwinding before `z_land` is covered causes over-flying the last block. Unwinding only AFTER exact free-fall trajectory `(y, vy, z, vz)` predicts solid coverage under `[floor(z_land), floor(z_land - 0.26)]` cuts falls dramatically.
3. **Unwrapped `cum_yaw` Accumulation (`wrap_target=False`):**
   - Passing wrapped targets near `+/-180 deg` into shortest-angle subtick rotation flips return direction into `360` spins whenever turn-out passes `180.1 deg`. Tracking continuous `cum_yaw` eliminates `360` spins completely.
4. **Climb-Layer Shadowing (`y` outer, `z` inner) & `in_body` Step-Down Lockout:**
   - Climbing `UP` onto `[0, bridge_y, fz]` raises `bridge_y` by `+1`. Searching `(z outer, y inner)` accidentally targeted lower `bridge_y - 1` blocks ahead instead of extending the new higher `bridge_y` layer.
   - Aiming near top edge (`v > 0.65`) on `south` faces at shallow pitch (`< corner_pitch`) repeatedly hits `UP` instead of `south`, wasting air ticks until `ent.y < bridge_y + 1.0`, after which `in_body` blocks placing at `bridge_y`. Aiming lower on `south` (`v = 0.36..0.56`) + fast downward pitch tracking (`min ease 0.58`) + automatic step-down catch (`floor(ent.y) - 1`) solves climb transitions.
5. **Why `Delayed Whip` Outperformed Early-Turn at High Speed (`delayed_090`: `0 falls` over 67 blocks):**
   - Holding `1-2` ticks (`50-100ms`) forward on jump takeoff keeps jump boost straight down `x=0.5` AND clears `dz_past > 0.1` so `south` faces aren't occluded behind the `UP` face when camera finishes turning back.

---

6. **Why Unwrapped Horizon `+/-186` Needed Expansion to `+/-214 deg`:**
   - When lateral drift pushed `pos.x` toward `0.05` or `0.95` while facing backward (`+/-175 deg`), clamping unwrapped yaw at `+/-186 deg` pinned the camera against `-174 deg` and prevented tracking the opposite side of the block face cleanly. Expanding to `+/-214 deg` + stronger takeoff centering lifted Stage 1 zero-fall-zero-ghost survivors to `45,883 / 250,000`, Stage 2 Gen 3 8-run clean survivors to `163`, and produced `14-15/16` stress survivors with **0 ghost reverts across all 25 top leaders (`0..300ms` ping)** and `39-42` block minimum chains even on worst-case RNG seeds.

## 3. Safe Non-Fall Angles & Geometry Reference (Verified Across 1.224M Runs)

| Phase / Condition | Safe Angle / Window | Why It Prevents Falling & Flags |
|---|---|---|
| **Takeoff / Jump Alignment** | `yaw_err <= 24 - 38 deg`, `pitch = 17 - 26 deg` (`centerCorr = clamp(-laneErr * 55, -24, 24)`) | Keeps `+0.2` sprint-jump boost aligned down `x = 0.5` so player stays inside `[0.22..0.78]` without drifting off side edges. |
| **Turn-Out Delay** | `1 - 2` air ticks (`50 - 100ms`), `0` if `slipFall` (`vy < 0.05`) | Holding forward `1-2` ticks clears the takeoff edge (`dzPast > 0.08`) before looking back, preventing early `UP` occlusion. |
| **Back-Facing Block Aim Yaw** | `+/-166 to +/-179 deg` unwrapped (`+/-214 deg` max horizon for side drift, never `+/-186` wall or `360` spin) | Keeps crosshairs centered on `south` / `up` block lane without snapping across `+/-180` back-and-forth. |
| **Air Placement Pitch Range** | `52 - 79 deg` normal chain; `80 - 85 deg` only on close-pass `south` (`dzPast in [0.08..0.45]`) | Below `52 deg` misses over top; fixed `55 deg` flatline flags AC; `> 86 deg` hits `UP` behind feet instead of extending `south`. |
| **South Face Target Height (`v`)** | `0.36 - 0.56` (center-lower band), `u in [0.16..0.84]` | Avoids top-edge (`v > 0.65`) where `ray` clips `UP` corner and causes step-down lockout. |
| **300ms Ping Safe Filter** | `dist <= 4.02 - 4.10`, `u in [0.09..0.91]`, `v >= 0.10` | Eliminates `S23` ghost-block reverts and `S08` setbacks at `200 - 300ms` latency (`0` ghosts across top 25 leaders). |
| **Climb (`UP`) Safety Gate** | Max `1` up per jump, only AFTER `placed >= 1` (`remTicks >= 3`, `z <= fz + 1.40`) | Ensures forward landing block is placed first (`fwd -> up -> fwd`, matching Oliver's slow-mo runs) before raising `bridge_y`. |
| **Pre-Land Unwind Trigger** | Predict Y-before-Z (`-0.30` AABB heel); start returning when `z_land` is solid AND `remTicks <= 2..3` (`remTicks <= 1` emergency) | Matches exact MC 1.8.9 `moveEntity` axis order so landing facing forward (`< 30 deg`) never triggers too early after an `UP` step. |
| **Edge Braking Backup** | If `tightAir` (`z + max(0.24, vz*1.55)`) and `yaw_err > 88 deg` -> WASD counter-tap (`S`) instead of walking off | Saves rare late-landings cleanly with real keyboard inputs (`0` sneak, `0` velocity hacks). |

### Slow-Mo Human Recording Findings (`TellyRecorder` at `0.40x` / `0.15x` Timer)
- Inspected **259** multi-block slow-mo `HUMAN` cycles (**995** blocks total, **428 `up`** = **43.0% climb**, best chain **49 blocks**).
- Key mouse movement pattern observed directly in ticks (e.g. Cycles 43 & 44): real human telly does **not** snap backward to `180 deg` and lock there; pitch rises smoothly once into `70-78 deg` and holds/drifts cleanly without per-block vertical bobbing, while yaw sweeps out obliquely (~`16-24 deg` short of `180`) and **already begins gliding back toward forward mid-air across placements** (`east -> up -> east` with `v = 0.89-0.92`!).
- Matching this continuous spring glide + `z`-outer front-block lookup + `77.2 deg` max normal `south` pitch cap eliminated 20Hz head jitter completely (`jit = 0` on 21/24 final viewer replays).

### Polar (`polar.top`) Cloud Heuristics Research Notes
- **Cloud Behavioral Engine & Mitigations:** Polar streams movement, rotation, and placement packets to a cloud statistical model rather than relying purely on rigid local tick thresholds. When flagged, it often applies delayed mitigations (throttling reach/placements/combat) before bans, so long-form behavioral consistency matters.
- **Strict Mouse Sensitivity GCD:** Polar extracts client GCD step size dynamically from deltas (`f^3 * 1.2`). Every yaw/pitch step MUST sit accurately on the client sensitivity grid.
- **Why Both Flat Macro AND 20Hz Head Jitter Flag Polar:**
  - *Flat/linear curves* (zero entropy, fixed pause, flat pitch, robotic repetition) fail statistical distribution checks.
  - *20Hz target-switching sawtooth jitter* (rapid `+18 / -20 / +15` deg/tick pitch reversals from per-block target teleporting) breaks human muscle acceleration smoothness (`C1` continuity) and stands out strongly in velocity/jerk distributions.
- **Target Aim Architecture:** Critically damped smooth camera springs (`omega ~ 24-34 rad/s`, zero 16ms white-noise stutter) paired with **per-jump human variance** (varied delay, turn speed, arc pitch, oblique offset, natural climb rhythm, subtle low-frequency human drift).

---

## 4. Massive Multi-Million Search Log
*(Populated automatically by `telly_sim/MassiveSearch.java`)*

### Automated Java 21 Massive Sweep Result
- Total episodes simulated: **1224000** in **110.01s** across 8 cores
- 16-run 4-ping x 4-seed Stress Survivors (`0 falls, 0 ghosts`): **0**
- Perfect AC + Survival (`16/16 clean`): **0**

| Archetype | Config | Clean (16) | Falls | Ghosts | Avg Blk | Climb % | Speed | Peak deg/s | Score |
|---|---|---|---|---|---|---|---|---|---|
| Silky Flow | `silky_389874` | 7/16 | 8 | 2 | 42.6 | 23% | 3.54 m/s | 1217 | 259.7 |
| Delayed Whip | `delayed_356914` | 6/16 | 10 | 8 | 37.3 | 24% | 2.75 m/s | 1384 | 131.9 |
| Oliver Wave | `oliver_374103` | 6/16 | 8 | 2 | 37.8 | 24% | 3.24 m/s | 1239 | 224.3 |
| Glance Low-FOV | `glance_391235` | 7/16 | 8 | 3 | 39.1 | 24% | 3.29 m/s | 1200 | 222.1 |
| Latency Tank | `latency_359816` | 6/16 | 9 | 5 | 43.4 | 23% | 3.00 m/s | 1422 | 210.0 |

### Automated Java 21 Massive Sweep Result
- Total episodes simulated: **1224000** in **111.93s** across 8 cores
- 16-run 4-ping x 4-seed Stress Survivors (`0 falls, 0 ghosts`): **0**
- Perfect AC + Survival (`16/16 clean`): **0**

| Archetype | Config | Clean (16) | Falls | Ghosts | Avg Blk | Climb % | Speed | Peak deg/s | Score |
|---|---|---|---|---|---|---|---|---|---|
| Silky Flow | `silky_375790` | 11/16 | 3 | 10 | 56.0 | 22% | 4.32 m/s | 1251 | 374.2 |
| Delayed Whip | `delayed_380380` | 9/16 | 6 | 8 | 48.6 | 21% | 4.34 m/s | 1342 | 284.7 |
| Oliver Wave | `oliver_370171` | 10/16 | 3 | 5 | 54.5 | 22% | 4.59 m/s | 1268 | 410.4 |
| Glance Low-FOV | `glance_383795` | 9/16 | 5 | 10 | 53.9 | 21% | 4.34 m/s | 1290 | 318.9 |
| Latency Tank | `latency_378142` | 9/16 | 5 | 7 | 49.9 | 22% | 4.42 m/s | 1271 | 323.1 |

### Automated Java 21 Massive Sweep Result
- Total episodes simulated: **1224000** in **113.90s** across 8 cores
- 16-run 4-ping x 4-seed Stress Survivors (`0 falls, 0 ghosts`): **0**
- Perfect AC + Survival (`16/16 clean`): **0**

| Archetype | Config | Clean (16) | Falls | Ghosts | Avg Blk | Climb % | Speed | Peak deg/s | Score |
|---|---|---|---|---|---|---|---|---|---|
| Silky Flow | `silky_390201` | 11/16 | 5 | 0 | 50.6 | 24% | 4.45 m/s | 1497 | 367.3 |
| Delayed Whip | `delayed_397819` | 10/16 | 6 | 0 | 48.3 | 25% | 4.49 m/s | 1445 | 336.0 |
| Oliver Wave | `oliver_378187` | 12/16 | 4 | 0 | 53.6 | 23% | 4.55 m/s | 1506 | 401.2 |
| Glance Low-FOV | `glance_350880` | 11/16 | 5 | 0 | 56.1 | 23% | 4.51 m/s | 1494 | 396.2 |
| Latency Tank | `latency_398913` | 11/16 | 5 | 0 | 59.2 | 23% | 4.64 m/s | 1506 | 411.5 |

### Automated Java 21 Massive Sweep Result
- Total episodes simulated: **1224000** in **162.81s** across 8 cores
- 16-run 4-ping x 4-seed Stress Survivors (`0 falls, 0 ghosts`): **0**
- Perfect AC + Survival (`16/16 clean`): **0**

| Archetype | Config | Clean (16) | Falls | Ghosts | Avg Blk | Climb % | Speed | Peak deg/s | Score |
|---|---|---|---|---|---|---|---|---|---|
| Silky Flow | `silky_395513` | 15/16 | 1 | 0 | 50.1 | 27% | 4.27 m/s | 1270 | 436.1 |
| Delayed Whip | `delayed_399608` | 14/16 | 2 | 0 | 50.8 | 21% | 4.65 m/s | 1454 | 422.6 |
| Oliver Wave | `oliver_371696` | 15/16 | 1 | 0 | 50.8 | 28% | 4.11 m/s | 1299 | 443.0 |
| Glance Low-FOV | `glance_376994` | 15/16 | 1 | 0 | 51.6 | 26% | 4.24 m/s | 1321 | 440.5 |
| Latency Tank | `latency_377998` | 14/16 | 2 | 0 | 50.1 | 21% | 4.70 m/s | 1442 | 411.2 |

### Automated Java 21 Massive Sweep Result
- Total episodes simulated: **1224000** in **134.09s** across 8 cores
- 16-run 4-ping x 4-seed Stress Survivors (`0 falls, 0 ghosts`): **0**
- Perfect AC + Survival (`16/16 clean`): **0**

| Archetype | Config | Clean (16) | Falls | Ghosts | Avg Blk | Climb % | Speed | Peak deg/s | Score |
|---|---|---|---|---|---|---|---|---|---|
| Silky Flow | `silky_380736` | 15/16 | 1 | 0 | 49.9 | 27% | 4.04 m/s | 1244 | 424.9 |
| Delayed Whip | `delayed_380759` | 14/16 | 2 | 0 | 49.7 | 26% | 4.09 m/s | 1404 | 402.6 |
| Oliver Wave | `oliver_385266` | 15/16 | 1 | 0 | 50.1 | 27% | 4.11 m/s | 1228 | 431.5 |
| Glance Low-FOV | `glance_391113` | 15/16 | 1 | 0 | 51.5 | 23% | 4.52 m/s | 1434 | 432.1 |
| Latency Tank | `latency_363076` | 15/16 | 1 | 0 | 52.4 | 26% | 4.32 m/s | 1460 | 452.4 |

### Zero-Jitter Spring Massive Sweep Result
- Total episodes simulated: **884000** in **94.12s** across 8 cores
- 16-run 4-ping x 4-seed Stress Survivors (`0 falls, 0 ghosts, max_jitter <= 2`): **1**
- Perfect AC + Survival (`16/16 clean`): **1**

| Archetype | Config | Clean (16) | Falls | Ghosts | Max Jitter | Avg Blk | Climb % | Speed | Peak deg/s | Score |
|---|---|---|---|---|---|---|---|---|---|---|
| Relaxed Human | `relaxed_244458` | 13/16 | 3 | 0 | 2 | 44.4 | 32% | 3.82 m/s | 1197 | 342.6 |
| Silky Flow | `silky_249400` | 15/16 | 1 | 0 | 2 | 53.6 | 28% | 4.63 m/s | 1504 | 468.9 |
| Delayed Whip | `delayed_246371` | 15/16 | 1 | 0 | 1 | 51.6 | 31% | 4.12 m/s | 1446 | 425.1 |
| Oliver Wave | `oliver_245744` | 15/16 | 1 | 0 | 1 | 56.0 | 24% | 5.06 m/s | 1539 | 494.9 |
| Glance Low-FOV | `glance_248797` | 16/16 | 0 | 0 | 1 | 53.6 | 29% | 4.33 m/s | 1514 | 467.5 |
| Latency Tank | `latency_241484` | 15/16 | 1 | 0 | 2 | 50.8 | 28% | 4.35 m/s | 1504 | 431.7 |
