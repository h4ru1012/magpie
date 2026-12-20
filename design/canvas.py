import json,io,sys
from icons import I
UI=json.load(io.open('ui.json',encoding='utf-8')) if len(sys.argv)>1 else []
b={};o=[]
for i,k in enumerate(I):
    f=f'Icon{k[0]}.dc.html'; o.append(f)
    b[f]={'x':(i%5)*480,'y':(i//5)*520,'w':400,'h':400,'title':f'아이콘 {k[0]} {k[1]}','page':'icons'}
for i,(n,t) in enumerate(UI):
    f=f'UI{n}.dc.html'; o.append(f)
    b[f]={'x':(i%5)*470,'y':(i//5)*964,'w':390,'h':844,'title':f'UI {n} {t}','page':'ui','radius':28}
pages=[{'id':'icons','name':'아이콘'}]+([{'id':'ui','name':'실제 UI'}] if UI else [])
json.dump({'v':3,'createdOnFiles':{'v':1,'at':'2026-12-20T13:20:00Z'},'title':'Magpie 아이콘·UI 시안','launch':{'view':'canvas','page':'icons'},'pages':pages,'boards':b,'order':o,'notes':{},'designSystems':[]},io.open('project/canvas.json','w',encoding='utf-8'),ensure_ascii=False,indent=1)
