# 고른 시안 P01 → 안드로이드 적응형 아이콘(108 격자 벡터). design 폴더에서 실행.
import io, math, re, os
from icons3 import BODY, BEAK, TAIL, BELLY, SCAP, WING, EYE, K, W_, B

# icons3.py 의 J['01'] 과 같은 변환: translate(54 54) rotate(-12) scale(.86) translate(-45.6 -32.6)
ROT, SC, CX, CY = math.radians(-12), .78, 45.6, 32.6   # 시안은 .86, 둥근 마스크에서 부리가 닿아 줄임


def tf(x, y):
    x, y = (x - CX) * SC, (y - CY) * SC
    return 54 + x * math.cos(ROT) - y * math.sin(ROT), 54 + x * math.sin(ROT) + y * math.cos(ROT)


def path(d):
    out, nums, cmd = [], [], None
    for t in re.findall(r'[MLCZ]|-?\d*\.?\d+', d):
        if t in 'MLCZ':
            cmd = t; out.append(t)
        else:
            nums.append(float(t))
            if len(nums) == 2:
                out.append('%.2f,%.2f' % tf(*nums)); nums = []
    return ' '.join(out)


def circle(cx, cy, r):
    (x, y), r = tf(cx, cy), r * SC
    return f'M{x - r:.2f},{y:.2f} a{r:.2f},{r:.2f} 0 1,0 {2 * r:.2f},0 a{r:.2f},{r:.2f} 0 1,0 {-2 * r:.2f},0 Z'


def p(d, c, extra=''):
    return f'    <path android:fillColor="{c}"{extra} android:pathData="{d}"/>\n'


HEAD = ('<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp" android:height="108dp"\n'
        '    android:viewportWidth="108" android:viewportHeight="108">\n')
fg = (HEAD + p(path(TAIL), K) + p(path(BEAK), K) + p(path(BODY), K) + p(path(BELLY), W_)
      + p(path(WING), B) + p(path(SCAP), W_) + p(circle(*EYE), '#2A2A2A')
      + p(circle(EYE[0] + .35, EYE[1] - .35, .38), W_) + '</vector>\n')
# 테마 아이콘: 한 색 실루엣, 흰 배는 구멍
mono = (HEAD + p(path(TAIL) + ' ' + path(BEAK), '#FFFFFF')
        + p(path(BODY) + ' ' + path(BELLY), '#FFFFFF', ' android:fillType="evenOdd"') + '</vector>\n')
res = os.path.join('..', 'app', 'src', 'main', 'res', 'drawable')
io.open(os.path.join(res, 'ic_launcher_fg.xml'), 'w', encoding='utf-8', newline='\n').write(fg)
io.open(os.path.join(res, 'ic_launcher_mono.xml'), 'w', encoding='utf-8', newline='\n').write(mono)
print('ok')
