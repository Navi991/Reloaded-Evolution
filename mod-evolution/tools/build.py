import sys,os,re,glob
sys.path.insert(0,'.')
from port import *
OUT=sys.argv[1]
os.makedirs(OUT+'/scripts',exist_ok=True)
SKIP_BASE={'AdiosUnico','CambiosWorldRooms','CheckDebilitados','ControlSafariHierbas','CreateCartels','CreateDoors','drawBigTrainerExt','DrawReflejo','GoCentroPokemon','HealingPokeCenter','HierbasSalvajes','KeyActionsCompra','NameLugar','NamePokemon','PkmnUnicoActivate','PokemonEntornoInteraction','ProtaTeleportation','ProtaVuelo','Sound_World','TenderoHabla','__none__'}
SKIP_GX={'GxIslaPaso','GxIslaHabla','GxIslaPaso2','GxOndaRoja','GxTeleFx','GxNubes','GxNubesMk','GxFondo','GxRivalGiga','__none__'}
def rep(s,a,b,n=None):
    c=s.count(a)
    assert c>0 and (n is None or c==n),(a,c)
    return s.replace(a,b)
EDITS={
 'PokemonPropioCheckExterior':[('if(!instance_exists((14)))exit; ','if(!instance_exists((14)))exit; if(variable_global_exists("GX_DINOUT")){ if(global.GX_DINOUT=1){ global.GX_DINOUT=0; if(instance_exists((16)) && global.room_out!=(-1) && !instance_exists((147))){ show_debug_message("[gx] Dinamax: vuelve a su Poke Ball al entrar"); instance_destroy(); exit; } } } ')],
 'AdjustmentsRoom':[('room=(2) || room=(720)','room=(2)')],
 'KeyActionsBattle':[('ex(«GxRivalGiga»); ',''),(' && global.pkmn2[0]!=102115','')],
}
gx=set(n for n in mod.values() if n.startswith('Gx'))-SKIP_GX
names=[l.split()[2] for l in open('changed.txt')]
report=[]
for n in names:
    if n in SKIP_BASE: continue
    b=toname(rd('old',n),old); o=toname(rd('mod',n),mod); t=toname(rd('new',n),new)
    for a,c in EDITS.get(n,[]): o=rep(o,a,c)
    m,c=merge(b,o,t)
    if c:
        report.append((n,c)); os.makedirs(OUT+'/conf',exist_ok=True)
        open(f'{OUT}/conf/{n}.txt','w',encoding='utf8').write(m); continue
    open(f'{OUT}/scripts/{n}.gml','w',encoding='latin1').write(m)
for n in sorted(gx):
    p=f'hand/{n}.gml'
    o=open(p,encoding='latin1').read() if os.path.exists(p) else toname(rd('mod',n),mod)
    open(f'{OUT}/scripts/{n}.gml','w',encoding='latin1').write(o)
# translate names
for f in glob.glob(OUT+'/scripts/*.gml'):
    s=open(f,encoding='latin1').read()
    if '⟦' in s: continue
    bad=[x for x in re.findall(r'«(\w+)»',s) if x not in newid and x not in gx]
    if bad: report.append((os.path.basename(f),'MISSING',sorted(set(bad))))
    else: open(f,'w',encoding='latin1').write(tonew(s,gx))
print(report)
# cross-check with transplant
from transplant import transplant
for n in names:
    if n in SKIP_BASE: continue
    b=toname(rd('old',n),old); o=toname(rd('mod',n),mod); t=toname(rd('new',n),new)
    for a,c in EDITS.get(n,[]): o=rep(o,a,c)
    s,f=transplant(b,o,t)
    if f: print('TRANSPLANT FAIL',n,f)
    p=f'{OUT}/scripts/{n}.gml'
    if os.path.exists(p):
        cur=open(p,encoding='latin1').read()
        if cur!=tonew(s,gx): print('DIFFERS',n)
    else:
        open(p,'w',encoding='latin1').write(tonew(s,gx)); print('from transplant',n)
