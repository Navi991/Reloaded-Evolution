import difflib,re
tok=lambda s: re.findall(r'"[^"]*"|\w+|\s+|.',s,re.S)
def find_all(s,sub):
    r=[];i=s.find(sub)
    while i>=0: r.append(i); i=s.find(sub,i+1)
    return r
def transplant(old,mod,theirs):
    o=tok(old); m=tok(mod)
    ops=[x for x in difflib.SequenceMatcher(None,o,m,autojunk=False).get_opcodes() if x[0]!='equal']
    # char offsets in old
    off=[0]
    for t in o: off.append(off[-1]+len(t))
    edits=[];fails=[]
    for op,a,b,c,d in ops:
        A,B=off[a],off[b]; ins=''.join(m[c:d]); dele=old[A:B]
        done=False
        for L in (40,80,160,320,20,10):
            for R in (40,80,160,20,10,0):
                left=old[max(0,A-L):A]; right=old[B:B+R]
                pos=find_all(theirs,left+dele+right)
                if len(pos)==1:
                    p=pos[0]+len(left); edits.append((p,p+len(dele),ins)); done=True; break
            if done: break
        if not done: fails.append((op,old[max(0,A-60):A],dele,ins[:120]))
    edits.sort()
    for x,y in zip(edits,edits[1:]):
        if x[1]>y[0]: fails.append(('overlap',x,y))
    s=theirs
    for p,q,ins in reversed(edits): s=s[:p]+ins+s[q:]
    return s,fails
