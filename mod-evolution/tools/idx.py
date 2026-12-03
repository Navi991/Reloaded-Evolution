def load(p):
    s={}
    for l in open(p,encoding='utf8',errors='replace'):
        t=l.split(' ')
        if t[0]=='script': s[int(t[1])]=t[2]
    return s
