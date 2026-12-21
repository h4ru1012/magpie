# 까치 사진(옆모습)을 보고 다시 그린 아이콘. 새 좌표는 사진을 좌우 뒤집어 1/10 로 줄인 것.
import io
from icons import page
K, W_, B, B2 = '#111111', '#FFFFFF', '#2F6BFF', '#1C3FA8'

# 머리·몸(검정): 작은 둥근 머리 → 등 → 꼬리 뿌리, 아래는 가슴 → 배
BODY = 'M76.4 20.2 C75 16.4 69.4 15.6 66.4 19 C63.6 22.2 60 25.4 55 27.4 C49 29.8 43.8 32.2 37.6 37 L39.6 41.4 C41.6 44.8 46.8 47.6 53 47.6 C61.8 47.6 68.2 42.6 70.6 35.6 C72.2 31 74.6 26.6 76.6 22.6 Z'
BEAK = 'M76 19.6 C79 19.8 82 20.6 84.6 21.8 C82 22.6 79 23 76.3 23.2 Z'
# 꼬리: 가늘고 길게, 끝으로 갈수록 좁아지며 둥글게 끝남
TAIL = 'M47.3 38.1 L41 35.2 C31 37.8 20 40.8 8.4 43.8 C6.8 44.3 6.9 46 8.6 46 C20 45.5 31 43.9 40.4 41.8 L44 43.2 Z'
BELLY = 'M65.6 30.6 C67.8 35.4 67.2 41 63 44.8 C60.4 47 56.6 47.9 52.6 47.7 C50 47.5 47.6 46.6 45.6 44.4 C49.6 41.2 54.6 35.6 60.4 31.6 C62.4 30.6 64 30.4 65.6 30.6 Z'
SCAP = 'M66.4 28.6 C61 28.4 55.6 29.2 50.6 31.2 C55.6 31.8 60.6 31.4 65.6 31.6 Z'   # 어깨 흰 줄
WING = 'M63.8 31.2 C56.8 31.6 48.8 33.6 41.2 36.6 C38.6 37.6 36 38.6 33.6 39.8 C39.6 40 46.4 39.6 52 38.2 C56.8 37 60.8 34.6 63.8 31.2 Z'
EYE = (69.4, 20.8, 1.15)
LEGS = 'M55.6 47 L54.2 55.8 M59 46.4 L58 55.8'


def bird(body=K, belly=W_, wing=B, scap=W_, eye='#2A2A2A', beak=None, tail=None, legs=None, tr=0, extra=''):
    s = f'<path transform="rotate({tr} 40.6 38.4)" d="{TAIL}" fill="{tail or body}"/>'
    if legs: s += f'<path d="{LEGS}" stroke="{legs}" stroke-width="1.6" stroke-linecap="round"/>'
    s += f'<path d="{BEAK}" fill="{beak or body}"/><path d="{BODY}" fill="{body}"/>'
    s += f'<path d="{BELLY}" fill="{belly}"/><path transform="rotate({tr*.45:.1f} 50 36)" d="{WING}" fill="{wing}"/><path d="{SCAP}" fill="{scap}"/>'
    if eye: s += f'<circle cx="{EYE[0]}" cy="{EYE[1]}" r="{EYE[2]}" fill="{eye}"/><circle cx="{EYE[0]+.35}" cy="{EYE[1]-.35}" r=".38" fill="#FFFFFF"/>'
    return s + extra


# 새 좌표 → 아이콘 칸(108 격자). cx,cy = 새 안에서 가운데로 올 점
def g(s, scale=1.0, rot=-6, cx=50, cy=34, dx=0, dy=0):
    return (f'<g transform="translate({54+dx} {54+dy}) rotate({rot}) scale({scale:.3f}) '
            f'translate({-cx} {-cy})">{s}</g>')


P = dict(tr=-24)          # 앉은 자세: 몸은 거의 수평, 꼬리는 아래로 늘어짐
S = .9
J = {}
J['01', '사진처럼', W_] = g(bird(), .86, -12, 45.6, 32.6)
J['02', '앉은 자세', W_] = g(bird(**P), S)
J['03', '파란 바탕', B] = g(bird(wing=B2, **P), S)
J['04', '하늘색 바탕', '#CFE6F7'] = g(bird(**P), S)
J['05', '가지에 앉은', W_] = g(bird(legs=K, **P)
                            + f'<path d="M42 56.4 C52 55.2 62 55.6 74 57.6" fill="none" stroke="{K}" stroke-width="2.4" stroke-linecap="round"/>', .86, -6, 50, 37)
J['06', '꼬리 끝 화살표', W_] = g(bird(**P)
                              + f'<path transform="rotate(-24 40.6 38.4)" d="M7.4 40.6 L4.2 45.2 L7.8 49.6" fill="none" stroke="{B}" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>', .88)
J['07', '노란 바탕', '#F4C430'] = g(bird(**P), S)
J['08', '크게 확대', W_] = g(bird(**P), 1.55, -4, 60, 31, 2, 4)
J['09', '흑백', W_] = g(bird(wing=K, **P), S)
J['10', '달 앞의 까치', '#16213A'] = '<circle cx="62" cy="47" r="20" fill="#F2E9C9"/>' + g(bird(**P), S)


def svg(k, size, r):
    return (f'<svg width="{size}" height="{size}" viewBox="18 18 72 72" role="img" aria-label="{k[1]}" '
            f'style="display: block; border-radius: {r}px; background: {k[2]}; flex: none">{J[k]}</svg>')


if __name__ == '__main__':
    import sys
    for k in J:
        body = f'''<div style="width: 400px; height: 400px; box-sizing: border-box; padding: 40px; background: #DDE1E6; display: flex; align-items: flex-end; justify-content: space-between">
{svg(k,232,56)}
<div style="display: flex; flex-direction: column; gap: 20px; align-items: center">{svg(k,64,32)}{svg(k,40,12)}</div>
</div>'''
        io.open(f'project/IconP{k[0]}.dc.html', 'w', encoding='utf-8', newline='\n').write(page(f'아이콘 P{k[0]} {k[1]}', body, 400, 400))
    io.open('sheet3.html', 'w', encoding='utf-8').write(
        '<meta charset=utf-8><body style="background:#DDE1E6;width:1280px;margin:0">' + ''.join(
            f'<div style="display:inline-block;margin:8px;font:14px sans-serif">{svg(k,220,52)}<div style="display:flex;gap:10px;margin-top:6px">{svg(k,44,22)}P{k[0]} {k[1]}</div></div>' for k in J))
    # 큰 바탕 그림(꼴 점검용)
    io.open('base3.html', 'w', encoding='utf-8').write(
        f'<meta charset=utf-8><body style="margin:0;background:#ccc"><svg width="900" height="500" viewBox="0 10 90 50" style="background:#fff">{bird(legs=K, tr=-24)}</svg>')
