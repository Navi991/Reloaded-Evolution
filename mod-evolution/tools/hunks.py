import sys,difflib,re,os
sys.path.insert(0,os.path.dirname(__file__))
from idx import load
D='../dump/'
tok=lambda s: re.findall(r'"[^"]*"|\w+|\s+|.',s)
def rd(v,n): return open(f'{D}{v}/scripts/{n}.gml',encoding='latin1').read()
names=[l.split()[2] for l in open('changed.txt')]
for n in names:
    o=tok(rd('old',n)); m=tok(rd('mod',n))
    print('=====',n)
    for op,a,b,c,d in difflib.SequenceMatcher(None,o,m,autojunk=False).get_opcodes():
        if op!='equal': print(' ',op,'@',repr(''.join(o[max(0,a-12):a]))[-70:],'|',repr(''.join(o[a:b]))[:200],'=>',repr(''.join(m[c:d])))
