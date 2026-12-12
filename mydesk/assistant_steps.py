"""Parse explicit step quantities independently of the language model."""
import re
import unicodedata


def _number(match):
    units = {'十':10,'百':100,'千':1000,'万':10000}
    raw = match[0].replace('两','二').replace('〇','零')
    raw = re.sub('[零一二三四五六七八九]',lambda m:str('零一二三四五六七八九'.index(m[0])),raw)
    result = partial = 0
    last_unit = 1
    pieces = re.findall(r'\d+(?:\.\d+)?|[十百千万]',raw)
    for index, part in enumerate(pieces):
        if part=='万':
            result += (partial or 1)*10000
            partial = 0
            last_unit = 10000
        elif part in units:
            last_unit = units[part]
            previous = pieces[index-1] if index else ''
            partial += (float(previous) if previous and previous not in units else 1)*last_unit
        elif index+1==len(pieces) or pieces[index+1]=='万':
            short = last_unit>=100 and len(part)==1 and index==len(pieces)-1
            partial += float(part)*(last_unit//10 if short else 1)
    total = result+partial
    if total>1000000:
        raise ValueError('步数或时间数值过大')
    return str(int(total)) if total==int(total) else str(total)


def step_fields(text, previous=None):
    result = dict(previous or {})
    source = unicodedata.normalize('NFKC',text)
    source = re.sub(r'\s+|一(?:下|次|轮|个计划|样)','',source)
    source = re.sub(r'(?<=\d),(?=\d{3}(?!\d))','',source)
    source = re.sub(r'[零〇一二两三四五六七八九十百千万\d]+(?:\.\d+万?)?',_number,source)
    if re.search(r'(?<!\d)-\d|负\d',source):
        raise ValueError('步数和用时不能是负数')
    times = []

    def duration(m):
        if m[3]:
            times.append(int(m[3]))
        elif m[1]:
            times.append(float(m[1])*60 + (30 if m[2] else 0))
        else:
            times.append(30)
        return ' '

    source = re.sub(r'(\d+(?:\.\d+)?)个?(半)?小时|半个?小时|(\d+)分(?:钟)?',duration,
                    source.replace('小时半','小时30分钟'))
    if times:
        if sum(times)!=int(sum(times)):
            raise ValueError('请用整分钟指定计划时长')
        result['minutes']=int(sum(times))
    if re.search(r'\d+\.\d+|\d+[:点时]|每隔|每次增加',source):
        raise ValueError('请用起始步数、目标步数和总分钟数描述本次计划')
    numbers = [int(item) for item in re.findall(r'\d+',source)]
    if len(numbers)==2 and re.search(r'到|至|从|起|目标|[-~→]',source):
        result['start'],result['target']=numbers
    elif len(numbers)==1:
        if re.search(r'(?:目标|终点|到|至|结束步数|设置为)[^0-9]*\d',source):
            result['target']=numbers[0]
        elif re.search(r'(?:从|起始|起点|开始步数|当前|现在)[^0-9]*\d|\d+步?(?:开始|起)',source):
            result['start']=numbers[0]
        elif 'start' not in result and 'target' in result:
            result['start']=numbers[0]
        elif 'start' in result and 'target' in result and not times and '步' not in source:
            result['minutes']=numbers[0]
        else:
            result['target']=numbers[0]
    elif numbers:
        raise ValueError('没有识别清楚，请说“从多少步到多少步，用多少分钟”')
    return result


def clarify_steps(fields):
    if 'start' not in fields:
        return '从多少步开始？'
    if not 0<=fields['start']<30000:
        fields.pop('start')
        return '起始步数需要在 0 到 29,999 之间，请重新输入。'
    if 'target' not in fields:
        return f"从 {fields['start']:,} 步开始，希望最终达到多少步？"
    if not fields['start'] < fields['target'] <= 30000:
        fields.pop('target')
        return '目标步数应高于起始步数，且不超过 30,000 步，请重新指定。'
    if 'minutes' not in fields:
        return f"从 {fields['start']:,} 步到 {fields['target']:,} 步，想用多长时间完成？"
    if not 1<=fields['minutes']<=1440:
        fields.pop('minutes')
        return '总时长需要在 1 到 1,440 分钟之间，请重新输入。'
    return None
