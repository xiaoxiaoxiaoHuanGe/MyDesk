"""Per-request token ledger. Rates are USD per million tokens, standard tier 2026-12-21."""
from contextvars import ContextVar
from datetime import datetime,timezone

METER=ContextVar('token_ledger',default=None)
SOL='gpt-6.2-sol'
PRICES={SOL:(2,.1,10),'gpt-6.3-astra':(8,.4,40),'gpt-6.1-terra':(1,.05,5),'gpt-6-luna':(.1,.01,.5)}
DS={'deepseek-flash':(.15,.003,.60),'deepseek-v4-pro':(.66,.022,1.98)}

def efforts(model):
    from .autopilot import identity
    family,_=identity(model)
    if family in ('pro','flash') or model in DS:return ['none','high','max']
    if model not in PRICES and not family:return []
    return (['none'] if family in ('terra','luna') else [])+['low','medium','high','xhigh','max']

def effort(w,model):
    default='none' if model.startswith('deepseek-') else 'medium'
    return w.get('reasoning:'+model,default) if efforts(model) else None

def bill(model,usage):
    usage=usage or {}
    inp=usage.get('input_tokens',usage.get('prompt_tokens'))
    out=usage.get('output_tokens',usage.get('completion_tokens'))
    if type(inp)!=int or type(out)!=int:return 0,0,0,None
    details=usage.get('input_tokens_details') or usage.get('prompt_tokens_details') or {}
    cached=details.get('cached_tokens',usage.get('prompt_cache_hit_tokens',0)) or 0
    if not 0<=cached<=inp:return inp,out,0,None
    if model in PRICES:
        a,b,c=PRICES[model]
        if inp>272000:a,b,c=a*2,b*2,c*1.5
        writes=details.get('cache_write_tokens',0) or 0
        long=(details.get('cache_write_tokens_details') or {}).get('ttl_12h_tokens',0) or 0
        charge=(inp-cached)*a+cached*b+out*c+a*(writes*.25+long*1.25)
    elif model in DS:
        a,b,c=DS[model]
        now=datetime.now(timezone.utc)
        peak=now.weekday()<5 and now.hour in (1,2,3,6,7,8,9)
        charge=((inp-cached)*a+cached*b+out*c)*(2 if peak else 1)
    else:return inp,out,cached,None
    return inp,out,cached,charge/1000000

class Ledger:
    def __init__(self,w):
        self.w=w
        self.db=w.db
        self.db.executescript('''CREATE TABLE IF NOT EXISTS token_usage(
          day TEXT, task TEXT, model TEXT, input INTEGER,output INTEGER,cached INTEGER,usd REAL);
          CREATE INDEX IF NOT EXISTS usage_task ON token_usage(task);
          CREATE INDEX IF NOT EXISTS usage_day ON token_usage(day);''')

    def add(self,task,model,usage):
        self.db.execute('INSERT INTO token_usage VALUES (?,?,?,?,?,?,?)',
                        (self.w.day(),task,model,*bill(model,usage)))

    def total(self,task=None,since=None):
        key,value=('task=?',task) if task else ('day>=?',since or self.w.day())
        r=self.db.execute('SELECT count(*) calls, count(*)-count(usd) unknown,coalesce(sum(input),0) input,'
            'coalesce(sum(output),0) output,coalesce(sum(cached),0) cached,coalesce(sum(usd),0) usd '
            'FROM token_usage WHERE '+key,(value,)).fetchone()
        return dict(r)

    def summary(self):
        return dict(today=self.total(),month=self.total(since=self.w.day()[:8]+'01'))
