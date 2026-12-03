import re,sys,os,subprocess,tempfile,json
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from idx import load
D='../dump/'
old=load(D+'old/index.txt'); mod=load(D+'mod/index.txt'); new=load(D+'new/index.txt')
newid={v:k for k,v in new.items()}
def rd(v,n): return open(f'{D}{v}/scripts/{n}.gml',encoding='latin1').read()
RX=re.compile(r'\b(ex\(|script_execute\(\()(\d{4,5})(?=[,)])')
def toname(s,m):
    def f(x):
        n=int(x.group(2))
        if n in m: return x.group(1)+'«'+m[n]+'»'
        return x.group(0)
    return RX.sub(f,s)
def tonew(s,gx):
    # names -> 1.9.3 ids for base scripts, plain names for mod scripts
    def f(x):
        nm=x.group(1)
        if nm in newid: return str(newid[nm])
        if nm in gx: return nm
        raise KeyError(nm)
    return re.sub(r'«(\w+)»',f,s)
tok=lambda s: re.findall(r'"[^"]*"|\w+|\s+|.',s,re.S)
def merge(base,ours,theirs):
    d=tempfile.mkdtemp()
    for n,s in (('b',base),('o',ours),('t',theirs)):
        open(f'{d}/{n}','w',encoding='utf8').write(''.join(json.dumps(t)+'\n' for t in tok(s)))
    r=subprocess.run(['git','merge-file','-p','--diff3',f'{d}/o',f'{d}/b',f'{d}/t'],capture_output=True,text=True)
    out=[];conf=0;state=None
    for l in r.stdout.splitlines():
        if l.startswith('<<<<<<<'): conf+=1; out.append('⟦OURS:'); continue
        if l.startswith('|||||||'): out.append('⟦BASE:'); continue
        if l.startswith('======='): out.append('⟦THEIRS:'); continue
        if l.startswith('>>>>>>>'): out.append('⟧'); continue
        out.append(json.loads(l))
    return ''.join(out),conf
