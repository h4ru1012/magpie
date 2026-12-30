# 고른 시안 P01 → 데스크톱 아이콘(PNG·ICO). design 폴더에서 실행, 렌더는 크롬 헤드리스(canvas/shot.sh 와 같은 방식).
import io, os, subprocess, sys
from icons3 import bird, K
from android_icon import SC
out = os.path.join('..', 'desktop', 'icons')
s = f'<g transform="translate(54 54) rotate(-12) scale({SC}) translate(-45.6 -32.6)">{bird(eye=None)}</g>'
html = ('<meta charset=utf-8><body style="margin:0;background:transparent">'
        f'<svg width="512" height="512" viewBox="18 18 72 72"><rect x="18" y="18" width="72" height="72" rx="16" fill="#FFFFFF"/>{s}</svg>')
io.open('desktop_icon.html', 'w', encoding='utf-8').write(html)
chrome = sys.argv[1]
png = os.path.abspath(os.path.join(out, 'magpie.png'))
subprocess.run([chrome, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--default-background-color=00000000',
                '--window-size=512,512', f'--screenshot={png}', 'file:///' + os.path.abspath('desktop_icon.html').replace('\\', '/')], check=True, capture_output=True)
from PIL import Image
im = Image.open(png).convert('RGBA')
im.save(os.path.join(out, 'magpie.ico'), sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
im.resize((256, 256), Image.LANCZOS).save(os.path.join('..', 'desktop', 'src', 'main', 'resources', 'magpie.png'))
im.resize((128, 128), Image.LANCZOS).save(os.path.join('..', 'extension', 'icon.png'))
os.remove('desktop_icon.html')
print('ok')
