"""Public HTML recommendation board. No game account or per-user requests."""
import asyncio
import re
from datetime import datetime, timedelta
from html.parser import HTMLParser
from zoneinfo import ZoneInfo

import aiohttp

SOURCE = 'https://g.aitags.cn/'
STATIONS = ('技术中心', '工作台', '制药台', '防具台')
ZONE = ZoneInfo('Asia/Shanghai')


class Board(HTMLParser):
    def __init__(self):
        super().__init__()
        self.level = self.card = self.field = self.map_name = None
        self.rows, self.codes = [], []
        self.market_time = self.code_time = ''
        self.password_section = False

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        classes = (a.get('class') or '').split()
        if 'wm-sec--pwd' in classes:
            self.password_section = True
        if 'wmp-block' in classes:
            self.level = a.get('data-level')
        if 'wmp-card' in classes:
            self.card = dict(level=self.level, total=a.get('data-total'), hour=a.get('data-hour'))
            self.rows.append(self.card)
        self.field = next((k for k in classes if k in (
            'dp-card-map','dp-card-code','wmp-sub','wmp-name','wmp-place')), None)

    def handle_endtag(self, tag):
        self.field = None
        if tag == 'section':
            self.password_section = False
        if tag == 'a':
            self.card = None

    def handle_data(self, value):
        text = value.strip()
        if not text:
            return
        if self.password_section and text.startswith('更新时间'):
            self.code_time = text
        if self.field == 'wmp-sub':
            self.market_time = text
        elif self.field == 'dp-card-map':
            self.map_name = text
        elif self.field == 'dp-card-code':
            self.codes.append(dict(name=self.map_name, code=text))
            self.map_name = None
        elif self.card is not None and self.field in ('wmp-name','wmp-place'):
            self.card[self.field[4:]] = text


def source_time(text, now):
    match = re.search(r'\b(\d\d-\d\d \d\d:\d\d)\b', text)
    if not match:
        raise ValueError('缺少来源时间')
    local = now.astimezone(ZONE)
    for year in (local.year, local.year-1):
        try:
            stamp = datetime.strptime(f'{year}-{match[1]}', '%Y-%m-%d %H:%M').replace(tzinfo=ZONE)
        except ValueError:
            continue
        if stamp <= local + timedelta(minutes=5):
            return stamp.isoformat()
    raise ValueError('来源时间无效')


def market(board, now):
    rows = {}
    for row in board.rows:
        if row['level'] not in ('1','2','3') or row.get('place') not in STATIONS:
            raise ValueError('未知制造台')
        level = int(row['level'])
        key = row['place'], level
        if key in rows or not 0 < len(row.get('name','')) <= 80:
            raise ValueError('推荐缺失或重复')
        if not all(re.fullmatch(r'-?[0-9]{1,10}',row.get(k) or '') for k in ('total','hour')):
            raise ValueError('收益格式异常')
        rows[key] = dict(row,level=level,total=int(row['total']),hour=int(row['hour']))
    return dict(at=source_time(board.market_time,now),
                rows=[rows[place,level] for place in STATIONS for level in (1,2,3)])


def passwords(board, now):
    if len(board.codes)!=6 or len({x['name'] for x in board.codes})!=6 or not all(
            0<len(x['name'] or '')<=16 and re.fullmatch('[0-9]{4}',x['code']) for x in board.codes):
        raise ValueError('每日密码不完整')
    return dict(at=source_time(board.code_time,now),rows=board.codes)


async def fetch():
    async with aiohttp.ClientSession(cookie_jar=aiohttp.DummyCookieJar(),
                                     timeout=aiohttp.ClientTimeout(total=10)) as session:
        async with session.get(SOURCE,allow_redirects=False) as response:
            if response.status != 200:
                raise ValueError('来源不可用')
            body = bytearray()
            async for chunk in response.content.iter_chunked(65536):
                body.extend(chunk)
                if len(body)>2_000_000:
                    raise ValueError('页面异常')
            return body.decode('utf-8')


async def refresh(previous, now):
    result = dict(previous)
    board = Board()
    try:
        board.feed(await fetch())
        board.close()
    except (ValueError, aiohttp.ClientError, asyncio.TimeoutError, OSError, AssertionError):
        board = Board()
    for key, parse in [('market',market),('passwords',passwords)]:
        old = previous.get(key,{})
        try:
            new = parse(board,now)
            if new['at'] < old.get('at',''):
                raise ValueError('来源时间回退')
            result[key] = dict(new,failed=False)
        except (ValueError, KeyError, TypeError):
            result[key] = dict(old,failed=True)
    return result


def view(cache, levels, now):
    local = now.astimezone(ZONE)
    out = {'levels': levels or {name:3 for name in STATIONS}}
    for key in ('market','passwords'):
        data = cache.get(key,{})
        stamp = datetime.fromisoformat(data['at']) if data.get('at') else None
        stale = not stamp or data.get('failed',False) or (
            local-stamp > timedelta(minutes=60) if key=='market' else local.date()!=stamp.date())
        out[key] = dict(data,stale=stale)
    chosen = [row for row in out['market'].get('rows',[]) if row['level']==out['levels'][row['place']]]
    if len(chosen)==4:
        out.update(selected=chosen,total=sum(r['total'] for r in chosen))
    return out
