import re
from pathlib import Path

text = Path("run/demise/telly_recording.txt").read_text(encoding="utf-8", errors="replace")
cycles = [l for l in text.splitlines() if l.startswith("#CYCLE ")]

def trap(t):
    if t <= 0: return 0.0
    if t >= 1: return 1.0
    if t < 0.25: return (8/3)*t*t
    if t <= 0.75: return (1/6) + (4/3)*(t - 0.25)
    u = 1 - t
    return 1.0 - (8/3)*u*u

for dur_ms, angle in [(190, 175.0), (210, 175.0), (140, 175.0)]:
    ticks = max(1, round(dur_ms / 50.0))
    prev = 0.0
    max_step = 0.0
    for i in range(1, ticks + 1):
        cur = trap(i / ticks) * angle
        max_step = max(max_step, abs(cur - prev))
        prev = cur
    print(f"TRAP sim dur={dur_ms}ms angle={angle}deg ticks={ticks} maxTickYaw={max_step:.1f}deg peakRate~{max_step*20:.0f}deg/s")

fell_smooth = [c for c in cycles if "act=BOT" in c and "prof=SMOOTH" in c and "out=FELL" in c]
chain_smooth = [c for c in cycles if "act=BOT" in c and "prof=SMOOTH" in c and "out=CHAIN" in c]
print(f"SMOOTH counts: CHAIN={len(chain_smooth)} FELL={len(fell_smooth)}")
for c in fell_smooth:
    m_id = re.search(r"id=(\d+)", c)
    m_dur = re.search(r"outDir=\S+ delay=\S+ dur=(\d+)ms", c)
    m_peak = re.search(r"peak=(\d+)deg/s", c)
    m_lp = re.search(r"landPause=(\d+)ms", c)
    m_blk = re.search(r"blk=(\d+)", c)
    m_je = re.search(r"jumpErr=([-\d.]+)", c)
    print(f"  FELL id={m_id.group(1) if m_id else '?'} blk={m_blk.group(1) if m_blk else '?'} dur={m_dur.group(1) if m_dur else '?'}ms peak={m_peak.group(1) if m_peak else '?'} landPause={m_lp.group(1) if m_lp else '?'}ms jumpErr={m_je.group(1) if m_je else '?'}")
