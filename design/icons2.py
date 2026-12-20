import io
from icons import page
K,W_,B='#111111','#FFFFFF','#2F6BFF'
BODY='M76 41 C76 33 70 29 63 29 C54 29 49 36 46 45 C43 54 38 60 32 66 L20 78 L27 85 L43 72 C46 73.5 50 74 53 74 C66 74 76 62 76 48 Z'
BELLY='M55 71 C55 60 63 53 74 52 C72 63 65 71 55 71 Z'
WING='M39 67 C41 54 48 46 60 46 C59 58 52 66 39 67 Z'
BEAK='M75 36.5 L88 42 L75.6 46 Z'
def bird(body=K,belly=W_,wing=B,eye=W_,beak=None,extra=''):
    return f'<path d="{BEAK}" fill="{beak or body}"/><path d="{BODY}" fill="{body}"/><path d="{BELLY}" fill="{belly}"/><path d="{WING}" fill="{wing}"/><circle cx="66.5" cy="39" r="2.8" fill="{eye}"/>{extra}'
def g(s,scale=1,dx=0,dy=0,rot=0): return f'<g transform="translate({54+dx} {54+dy}) rotate({rot}) scale({scale*.86:.3f}) translate(-54 -56)">{s}</g>'
J={}
J['A','다듬은 기본',W_]=g(bird())
J['B','까만 밤',K]=g(bird(body=W_,belly='#C9CFD8',wing=B,eye=K))
J['C','파란 하늘',B]=g(bird(wing=W_))
J['D','가지에 앉은',W_]=g(bird(),.95,0,-4)+f'<path d="M30 76 H78" stroke="{K}" stroke-width="4.6" stroke-linecap="round"/><path d="M50 63 V75 M57 62 V75" stroke="{K}" stroke-width="2.8"/>'
tail=f'<path d="M43 60 L31 72 L25 66 L22 87 L43 84 L37 78 L49 66 Z" fill="{K}"/>'
J['E','화살표 꼬리',W_]=g(tail+f'<path d="{BEAK}" fill="{K}"/><path d="M76 41 C76 33 70 29 63 29 C54 29 49 36 46 45 C44 51 41 56 39 61 C40 69 46 74 53 74 C66 74 76 62 76 48 Z" fill="{K}"/><path d="{BELLY}" fill="{W_}"/><path d="M42 64 C44 53 50 46 60 46 C59 57 53 63 42 64 Z" fill="{B}"/><circle cx="66.5" cy="39" r="2.8" fill="{W_}"/>',.95)
J['F','재생 날개',W_]=g(f'<path d="{BEAK}" fill="{K}"/><path d="{BODY}" fill="{K}"/><path d="M50 46 L68 56 L50 66 Z" fill="{B}" stroke="{B}" stroke-width="4" stroke-linejoin="round"/><circle cx="66.5" cy="38" r="2.8" fill="{W_}"/>')
J['G','올려다보는','#F4C430']=g(bird(wing=B),.95,2,-1,-28)
fat='M80 44 C80 33 72 27 62 27 C46 27 36 40 36 56 C36 69 45 77 57 77 C71 77 80 66 80 52 Z'
J['H','통통한',W_]=g(f'<path d="M40 56 L20 69 L25 77 L46 70 Z" fill="{K}"/><path d="M79 41 L89 46 L79.5 50 Z" fill="#E8912D"/><path d="{fat}" fill="{K}"/><path d="M53 74 C53 61 64 53 78 54 C77 66 68 75 53 74 Z" fill="{W_}"/><path d="M38 62 C40 50 47 45 57 46 C57 57 51 64 38 62 Z" fill="{B}"/><circle cx="68" cy="41" r="3.6" fill="{W_}"/><path d="M55 77 V84 M64 76 V84" stroke="#E8912D" stroke-width="3.4" stroke-linecap="round"/>',.95,0,0)
J['I','선 하나',W_]=g(f'<path d="{BODY}" fill="none" stroke="{K}" stroke-width="4.6" stroke-linejoin="round"/><path d="M76 36.5 L87 42 L76 46" fill="none" stroke="{K}" stroke-width="4.6" stroke-linejoin="round" stroke-linecap="round"/><path d="M37 66 C50 66 58 59 60 47" fill="none" stroke="{B}" stroke-width="4.6" stroke-linecap="round"/><circle cx="65" cy="40" r="3" fill="{K}"/>',.95)
J['J','반짝이를 문',K]=g(bird(body=W_,belly='#C9CFD8',wing=B,eye=K),.95,-5,3)+'<path d="M78 33 L80.4 40.6 L88 43 L80.4 45.4 L78 53 L75.6 45.4 L68 43 L75.6 40.6 Z" transform="translate(-1.5 2.5)" fill="#F4C430"/>'
J['K','크게 확대',W_]=g(bird(),1.95,-11,19)
J['L','깃 두 겹','#E6EBF2']=g(bird(wing='#123A9C',extra=f'<path d="M44 60 C47 52 52 48 60 46 C59 54 54 59 44 60 Z" fill="{B}"/><path d="M24 78.5 L38 66" stroke="{B}" stroke-width="2.6" stroke-linecap="round"/>'))
def svg(k,size,r):
    return f'<svg width="{size}" height="{size}" viewBox="18 18 72 72" role="img" aria-label="{k[1]}" style="display: block; border-radius: {r}px; background: {k[2]}; flex: none">{J[k]}</svg>'
if __name__=='__main__':
    for k in J:
        body=f'''<div style="width: 400px; height: 400px; box-sizing: border-box; padding: 40px; background: #DDE1E6; display: flex; align-items: flex-end; justify-content: space-between">
{svg(k,232,56)}
<div style="display: flex; flex-direction: column; gap: 20px; align-items: center">{svg(k,64,32)}{svg(k,40,12)}</div>
</div>'''
        io.open(f'project/Icon01{k[0]}.dc.html','w',encoding='utf-8',newline='\n').write(page(f'아이콘 1{k[0]} {k[1]}',body,400,400))
    io.open('sheet2.html','w',encoding='utf-8').write('<meta charset=utf-8><body style="background:#DDE1E6;width:1280px;margin:0">'+''.join(f'<div style="display:inline-block;margin:8px;font:14px sans-serif">{svg(k,190,46)}<div style="display:flex;gap:10px;margin-top:6px">{svg(k,44,22)}{k[0]} {k[1]}</div></div>' for k in J))
