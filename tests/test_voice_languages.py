import base64
import unittest
from unittest.mock import AsyncMock, patch

from mydesk.assistant_api import transcribe
from mydesk.assistant_store import DEFAULTS


class VoiceLanguageTests(unittest.IsolatedAsyncioTestCase):
    voice = base64.b64encode(b'\x00\x00\x00\x20ftypM4A mock recording').decode()

    async def transcribed(self, result, endpoint=DEFAULTS['base_url']):
        with patch('mydesk.assistant_api.api', AsyncMock(return_value=result)) as client:
            answer = await transcribe({'base_url': endpoint}, self.voice)
        client.assert_awaited_once()
        self.assertEqual('audio/transcriptions', client.await_args.args[1])
        form = client.await_args.kwargs['form']
        fields = [(field['name'], value) for field, _, value in form._fields]
        return answer['text'], fields

    async def test_zh_first_with_english_terms_numbers_and_only_two_hints(self):
        text = '查一下 GitHub Actions，明早 10:30 开 Zoom 会议。'
        answer, fields = await self.transcribed(dict(text=' '+text+' ',languages=[{'code':'zh'},{'code':'en'}]))
        self.assertEqual(text,answer)
        self.assertIn(('model','gpt-transcribe'),fields)
        self.assertEqual(['zh','en'],[v for k,v in fields if k=='languages[]'])
        self.assertNotIn('language',dict(fields))
        self.assertIn('简体中文',dict(fields)['prompt'])
        self.assertIn('英文',dict(fields)['prompt'])
        self.assertEqual(base64.b64decode(self.voice),dict(fields)['file'])

    async def test_short_replies_still_work(self):
        for value in ['6256','6,256 步','OpenAI API','二十分钟','查一下 VPS 的 IP']:
            result,_=await self.transcribed(dict(text=value,languages=[]))
            self.assertEqual(result,value)

    async def test_other_languages_are_rejected_whole_not_stripped_into_a_command(self):
        for value in ['안녕하세요','こんにちは','اطلب','Привет','не 提交一次 9000 步','...','🎙️']:
            with self.subTest(value=value), self.assertRaisesRegex(ValueError,'中文|有效指令'):
                await self.transcribed(dict(text=value))
        with self.assertRaisesRegex(ValueError,'中文'):
            await self.transcribed(dict(text='Merci beaucoup',languages=[{'code':'fr'}]))

    async def test_custom_endpoint_uses_compatible_chinese_hint(self):
        text,fields=await self.transcribed(dict(text='我今天要做什么'),endpoint='https://example.org/v1')
        self.assertEqual('我今天要做什么',text)
        self.assertIn(('model','gpt-4o-mini-transcribe'),fields)
        self.assertIn(('language','zh'),fields)
        self.assertNotIn('languages[]',dict(fields))
        self.assertIn('英文',dict(fields)['prompt'])
