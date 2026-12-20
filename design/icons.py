import json,io
K,W_,B,G='#111111','#FFFFFF','#2F6BFF','#E9ECEF'
I={}
# every mark is drawn in Android's 108 grid and stays inside the 66-unit safe circle
I['01','내려앉은 까치',W_]=f'''<path d="M30 80 L50 56 L58 63 L38 84 Z" fill="{K}"/><path d="M44 58 C44 42 54 33 66 33 C75 33 80 39 80 46 C80 62 69 71 56 71 C49 71 44 66 44 58 Z" fill="{K}"/><path d="M60 69 C70 67 77 59 79 50 C70 51 61 58 60 69 Z" fill="{G}"/><path d="M46 60 C50 50 58 47 66 48 C64 58 56 64 46 64 Z" fill="{B}"/><path d="M78 41 L89 45 L79 49 Z" fill="{K}"/><circle cx="71" cy="42" r="2.4" fill="{W_}"/>'''
I['02','꼬리가 화살표',K]=f'''<path d="M54 84 L36 64 L47 64 L47 46 C47 36 53 29 62 29 C70 29 74 34 74 40 L83 43 L74 47 C73 55 68 60 61 62 L61 64 L72 64 Z" fill="{W_}"/><circle cx="65" cy="39" r="2.6" fill="{K}"/>'''
I['03','M 글자',W_]=f'''<path d="M31 76 V36 L54 60 L77 36 V76" fill="none" stroke="{K}" stroke-width="12" stroke-linejoin="miter"/><path d="M45.5 51 L54 60 L62.5 51 L54 76 Z" fill="{B}"/>'''
I['04','까치 얼굴',B]=f'''<path d="M28 82 C26 48 38 30 57 30 C72 30 80 41 80 52 C80 68 70 74 66 82 Z" fill="{K}"/><path d="M77 45 L93 55 L77 60 Z" fill="{W_}"/><path d="M39 82 C41 70 52 64 66 70 C67 74 67 78 66 82 Z" fill="{W_}"/><circle cx="62" cy="48" r="5" fill="{W_}"/><circle cx="63.2" cy="48" r="2.4" fill="{K}"/>'''
I['05','반짝이를 문 까치','#F4C430']=f'''<path d="M22 70 C22 48 32 36 47 36 C58 36 64 43 65 51 L75 55 L64 60 C61 72 50 80 36 80 C28 80 22 77 22 70 Z" fill="{K}"/><circle cx="52" cy="48" r="3" fill="{W_}"/><path d="M27 74 C30 62 40 58 51 62 C48 70 40 75 27 74 Z" fill="{W_}"/><path d="M81 42 L84.5 52.5 L95 56 L84.5 59.5 L81 70 L77.5 59.5 L67 56 L77.5 52.5 Z" fill="{W_}"/>'''
I['06','재생 부리',K]=f'''<circle cx="46" cy="54" r="22" fill="{W_}"/><path d="M62 38 L88 54 L62 70 Z" fill="{B}" stroke="{K}" stroke-width="4" stroke-linejoin="round"/><circle cx="46" cy="48" r="4" fill="{K}"/>'''
I['07','깃털',W_]=f'''<path d="M74 26 C50 28 36 44 37 68 L43 68 C64 66 76 50 74 26 Z" fill="{K}"/><path d="M74 26 C72 46 62 60 43 68 L37 68 C42 52 54 38 74 26 Z" fill="{B}"/><path d="M34 82 L40 66 L66 37" fill="none" stroke="{W_}" stroke-width="3" stroke-linecap="round"/><path d="M33 84 L40 66" fill="none" stroke="{K}" stroke-width="5" stroke-linecap="round"/>'''
I['08','둥지',W_]=f'''<path d="M45 28 L69 42 L45 56 Z" fill="{B}" stroke="{B}" stroke-width="4" stroke-linejoin="round"/><path d="M27 59 H81 C81 72 70 81 54 81 C38 81 27 72 27 59 Z" fill="{K}"/><path d="M33 66 C44 63 52 70 75 65 M37 73 C50 69 58 77 71 71" fill="none" stroke="{W_}" stroke-width="2.6" stroke-linecap="round"/><path d="M24 59 H84" stroke="{K}" stroke-width="5" stroke-linecap="round"/>'''
px=["......KKK.","......KOKY","......KKK.","..KKKKWWW.",".KBBBKWW..","KKBBBKWW..","KK.KKKK...","....Y.Y..."]
cm={'K':K,'W':W_,'B':B,'O':W_,'Y':'#E07A1F'}
I['09','픽셀 까치','#A9DDF2']=''.join(f'<rect x="{24+x*6}" y="{30+y*6}" width="6.15" height="6.15" fill="{cm[c]}"/>' for y,r in enumerate(px) for x,c in enumerate(r) if c!='.')
I['10','날아오는 까치',B]=f'''<path d="M50 44 C40 33 30 33 23 41 C29 43 31 46 32 51 C38 50 40 53 41 57 C45 56 48 57 50 60 Z" fill="{K}"/><path d="M58 44 C68 33 78 33 85 41 C79 43 77 46 76 51 C70 50 68 53 67 57 C63 56 60 57 58 60 Z" fill="{K}"/><path d="M36 41 C42 42 47 46 50 51 L50 56 C46 52 41 50 37 49 Z M72 41 C66 42 61 46 58 51 L58 56 C62 52 67 50 71 49 Z" fill="{W_}"/><path d="M54 25 L58 32 C61 35 61 40 60 46 L58 62 L63 78 L54 85 L45 78 L50 62 L48 46 C47 40 47 35 50 32 Z" fill="{K}"/>'''
def fit(key,scale,dx=0,dy=0):
    for k in I:
        if k[0]==key: I[k]=f'<g transform="translate({54+dx} {54+dy}) scale({scale}) translate(-54 -54)">{I[k]}</g>'
fit('01',.9,-2); fit('03',.8,0,-2); fit('04',.84,-3.5,-1); fit('05',.84,-3,-2); fit('06',.88,-2); fit('07',.95); fit('08',.88); fit('09',.95)
def svg(k,size,radius): 
    n,t,bg=k
    return f'<svg width="{size}" height="{size}" viewBox="18 18 72 72" role="img" aria-label="{t}" style="display: block; border-radius: {radius}px; background: {bg}; flex: none">{I[k]}</svg>'
def page(title,body,w,h,css=''):
    return f'''<!doctype html>
<html lang="ko">
<head>
<meta charset="utf-8">
<title>{title}</title>
<script src="./support.js"></script>
</head>
<body>
<x-dc>
<helmet>
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Noto+Sans+KR:wght@400;500;700;900&amp;display=swap">
<style>
body{{margin:0}}
a{{color:#2557D6}}a:hover{{color:#173B99}}
{css}</style>
</helmet>
{body}
</x-dc>
<script type="text/x-dc" data-dc-script data-props='{{"$preview":{{"width":{w},"height":{h}}}}}'>
class Component extends DCLogic {{
renderVals() {{ return {{}}; }}
}}
</script>
</body>
</html>
'''
if __name__=='__main__':
    for i,k in enumerate(I):
        n,t,bg=k
        body=f'''<div style="width: 400px; height: 400px; box-sizing: border-box; padding: 40px; background: #DDE1E6; display: flex; align-items: flex-end; justify-content: space-between">
{svg(k,232,56)}
<div style="display: flex; flex-direction: column; gap: 20px; align-items: center">{svg(k,64,32)}{svg(k,40,12)}</div>
</div>'''
        io.open(f'project/Icon{n}.dc.html','w',encoding='utf-8',newline='\n').write(page(f'아이콘 {n} {t}',body,400,400))
    sheet=''.join(f'<div style="display:inline-block;margin:12px;font:14px sans-serif">{svg(k,220,52)}<div style="display:flex;gap:12px;margin-top:8px">{svg(k,48,24)}{k[0]} {k[1]}</div></div>' for k in I)
    io.open('sheet.html','w',encoding='utf-8').write('<meta charset=utf-8><body style="background:#DDE1E6;width:1280px">'+sheet)
