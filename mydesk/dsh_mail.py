"""Private IMAP bridge for bounded, on-demand header searches. No changes to the feed."""
import asyncio
from datetime import datetime,timedelta,timezone
import re

from .config import mail_accounts
from .providers import mail_connection,mail_uidvalidity,parse_mail,fetch_mail_body


def search_headers(spec,days):
    if type(days)!=int or not 1<=days<=90:raise ValueError('邮件查询范围为 1 至 90 天')
    cutoff=datetime.now(timezone.utc)-timedelta(days=days)
    with mail_connection(spec) as client:
        client.login(spec['username'],spec['password'])
        if client.select(spec.get('mailbox','INBOX'),readonly=True)[0]!='OK':raise ValueError('不能读取文件夹')
        validity=mail_uidvalidity(client)
        ok,raw=client.uid('search',None,'SINCE',cutoff.strftime('%d-%b-%Y'))
        if ok!='OK':raise ValueError('邮件查询未完成')
        ids=[uid for uid in raw[0].split() if uid.isdigit()]
        result=[]
        for offset in range(0,min(100,len(ids)),25):
            batch=ids[::-1][offset:offset+25]
            ok,parts=client.uid('fetch',b','.join(batch),'(UID FLAGS INTERNALDATE BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE)]<0.4096>)')
            if ok!='OK':raise ValueError('邮件索引不可用')
            for row in parts:
                if not isinstance(row,tuple):continue
                uid=re.search(rb'\bUID (\d+)',row[0])
                if uid and uid[1] in batch:
                    result.append(dict(parse_mail(row[1],row[0],uid[1].decode()),validity=validity))
        return dict(items=sorted(result,key=lambda x:int(x['id']),reverse=True),truncated=len(ids)>100)


async def inbox_window(rt,days):
    accounts=[(k,v) for k,v in mail_accounts(rt.config).items() if v.get('enabled',True)]
    async def fetch(k,spec):
        try:
            async with rt.mail_detail_limit:
                result=await asyncio.to_thread(search_headers,spec,days)
                return dict(items=[dict(x,account=k) for x in result['items']],truncated=result['truncated'])
        except Exception:return dict(items=[],truncated=True)
    rows=await asyncio.gather(*(fetch(k,v) for k,v in accounts[:4]))
    items=[i for r in rows for i in r['items']]
    items.sort(key=lambda x:x['received_at'] or '',reverse=True)
    return dict(items=items[:160],partial=len(accounts)>4 or len(items)>160 or any(r['truncated'] for r in rows))


async def read_one(rt,account,uid,validity):
    spec=mail_accounts(rt.config).get(account)
    if not spec or not spec.get('enabled',True) or not re.fullmatch('[0-9]{1,18}',uid):
        raise ValueError('邮件索引无效')
    try:
        async with rt.mail_detail_limit:
            detail=await asyncio.to_thread(fetch_mail_body,spec,uid,validity)
    except Exception:raise ValueError('正文不可用，请重新检索') from None
    return dict(body=detail['body'][:5500],truncated=detail['truncated'] or len(detail['body'])>5500)
