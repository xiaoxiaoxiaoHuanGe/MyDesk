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


# Match only a complete instruction with an explicit count. Neither the model
# nor an unfinished plan may supply a number for an immediate dispatch.
_COUNT = re.compile(r'[零〇一二两三四五六七八九十百千万\d]+(?:\.\d+万)?')
_SUBMIT = re.compile(r'提交|上报|上传|同步')
_ONCE = re.compile(r'(?<![零〇一二两三四五六七八九十百千万\d])(?:一次性|一次|单次|一下|1次)')
_DEPLOYMENT = re.compile(
    r'网站|网页|站点|服务|容器|版本|镜像|端口|主机|机器|域名|服务器|升级|上线|发行|发布|回滚|脚本|代码|项目|'
    r'仓库|应用|环境|集群|docker|compose|k8s|nginx|github|https?://|v\d+\.', re.I)
_STEPS = re.compile(r'步数|微信运动|[0-9零一二三四五六七八九十百千万两]\s*步')
_FOLLOWUP = re.compile(
    r'(?:从|以|起始|起点|开始|当前|现在|目标|终点|用时|耗时|总共|时长|用|改为|改成|设置为|设为|是|就|到|至|'
    r'步|个|半|小时|分钟?|吧|[零〇一二两三四五六七八九十百千万\d.,，。!！\s])+')


def step_intent(text, pending):
    """Only correct a homophone in a step context. Keep the original transcript."""
    if _DEPLOYMENT.search(text):
        return 'deployment'
    if '部署' in text:
        if not re.search(r'到|至|从|提交|上报|小时|分钟|起点|目标', text):
            return 'deployment'
        if _STEPS.search(text) or '微信部署' in re.sub(r'\s+', '', text) or (
                pending and _FOLLOWUP.fullmatch(text.replace('部署', ''))):
            return 'step_homophone'
        return 'ambiguous'
    if _STEPS.search(text):
        return 'steps'
    if pending and _FOLLOWUP.fullmatch(text):
        return 'followup'
    return None


def step_progress(run):
    if not run:
        return '目前没有步数计划。'
    state = {'waiting':'等待下一次提交', 'running':'执行中', 'paused':'已暂停',
             'completed':'已完成', 'stopped':'已终止'}.get(run['status'], '待核实')
    last = run.get('last_success')
    progress = f'最近确认 {last:,} 步' if last is not None else '尚未确认成功提交'
    return f"本轮目标 {run['params']['target']:,} 步，{state}，{progress}。"

_WORDS = re.compile(
    r'麻烦|请|直接|帮我|帮|给我|把|将|现在|立即|马上|今天|这次|只要|只需(?:要)?|只|就行了?|即可|就好|就|'
    r'微信运动|微信|步数|步|目标|设置为|设为|改为|为|是|到|提交|上报|上传|同步|[,:。!]')


def single_submission(text, *, awaiting_count=False):
    """Return the count, 'missing' to ask for it, or None for another intent."""
    source = unicodedata.normalize('NFKC',text).strip()
    source = re.sub(r'(?<=\d),(?=\d{3}(?!\d))','',source)
    if re.search(r'\d\s+\d',source) and (_SUBMIT.search(source) or awaiting_count):
        raise ValueError('请只提供一个明确的步数，本次未提交。')
    source = re.sub(r'\s+','',source)
    source = re.sub(r'(?:吧|就可以了|就好了|就行了?)[。!]?$','',source)
    followup = awaiting_count and re.fullmatch(r'(?:步数(?:为|是)?)?'+_COUNT.pattern+r'步?[。!]?',source)
    if not followup:
        if not (_SUBMIT.search(source) or
                (re.search('直接|一次性|单次',source) and re.search('设为|设置为|改为',source))):
            return None
        if not _ONCE.search(source) and re.search('分钟|小时|分次|逐步|分批|每隔|从.+(?:到|至)',source):
            return None
        source = _ONCE.sub(' ',source)
    # Never fall back to filling in a prior plan after recognizing a submit verb.
    if '次' in source or re.search(r'(?<![\d.])[0零〇]+万',source):
        raise ValueError('本次未提交。请只指定一个整数步数，例如“提交一次 6000 步”。')
    values = list(_COUNT.finditer(source))
    if len(values)>1 or re.search(r'[-−负]\d|负[零一二两三四五六七八九十百千万]|\d+\.\d+(?![\d万])',source):
        raise ValueError('单次提交请只填写一个 0 到 30,000 之间的整数步数。')
    if _WORDS.sub('',_COUNT.sub(' ',source)).strip():
        raise ValueError('没有识别出明确的单次步数指令，本次未提交。')
    if not values:
        return 'missing'
    try:
        return int(_number(values[0]))
    except (ValueError,OverflowError):
        raise ValueError('单次提交的步数无效，请输入 0 到 30,000 之间的整数。') from None


def step_fields(text, previous=None):
    result = dict(previous or {})
    source = unicodedata.normalize('NFKC',text)
    if re.search(r'\d\s+\d|或者?|还是|也许|大概|可能|分钟?后|小时后|稍后|等会|每小时|每分钟', source):
        raise ValueError('步数或用时有歧义，请指定一组确切的起点、目标和总用时。')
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

    source = source.replace('小时半','小时30分钟')
    duration_pattern = r'(\d+(?:\.\d+)?)个?(半)?小时|半个?小时|(\d+)分(?:钟)?'
    durations = list(re.finditer(duration_pattern, source))
    if len(durations)>1 and not (
            len(durations)==2 and durations[0][1] and not durations[0][2] and durations[1][3]
            and durations[0].end()==durations[1].start() and int(durations[1][3])<60):
        raise ValueError('识别到多个用时，请只指定一个总时长。')
    source = re.sub(duration_pattern, duration, source)
    if times:
        if sum(times)!=int(sum(times)):
            raise ValueError('请用整分钟指定计划时长')
        result['minutes']=int(sum(times))
    if re.search(r'\d+\.\d+|\d+[:点时]|每隔|每次增加',source):
        raise ValueError('请用起始步数、目标步数和总分钟数描述本次计划')
    numbers = [int(item) for item in re.findall(r'\d+',source)]
    if len(numbers)==2 and re.search(r'到|至|从|起|目标|[-~→]',source):
        if not times:
            result.pop('minutes', None)
        result['start'],result['target']=numbers
    elif len(numbers)==1:
        if re.search(r'(?:目标|终点|到|至|结束步数|设置为)[^0-9]*\d',source):
            result['target']=numbers[0]
        elif re.search(r'(?:从|起始|起点|开始步数|当前|现在)[^0-9]*\d|\d+步?(?:开始|起)',source):
            result['start']=numbers[0]
        elif previous is not None and 'start' not in result:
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
        target = fields.pop('target')
        return f"目标 {target:,} 步应高于起始值 {fields['start']:,} 步，且不超过 30,000 步。请重新指定目标。"
    if 'minutes' not in fields:
        return f"从 {fields['start']:,} 步到 {fields['target']:,} 步，想用多长时间完成？"
    if not 1<=fields['minutes']<=1440:
        fields.pop('minutes')
        return '总时长需要在 1 到 1,440 分钟之间，请重新输入。'
    return None
