import unittest
from urllib.parse import urlsplit
from unittest.mock import patch

from aiohttp import ClientSession, web
from aiohttp.test_utils import TestServer

from mydesk import daily_quote


class NextQuoteTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.requests = []
        self.lines = []

        async def poem(request):
            self.requests.append(request.query)
            return web.json_response(self.lines.pop(0))

        app = web.Application()
        app.router.add_get("/", poem)
        self.server = TestServer(app)
        await self.server.start_server()
        self.addAsyncCleanup(self.server.close)
        self.session = ClientSession()
        self.addAsyncCleanup(self.session.close)
        url = str(self.server.make_url("/?" + urlsplit(daily_quote.URL).query))
        self.enterContext(patch.object(daily_quote, "URL", url))

    async def test_duplicate_is_retried_with_a_distinct_poetry_request(self):
        self.lines = [
            {"hitokoto": " 行到水穷处，坐看云起时。 "},
            {"hitokoto": "明月松间照，清泉石上流。", "type": "i", "from": "山居秋暝", "from_who": "王维"},
        ]
        result = await daily_quote.next_quote(self.session, "行到水穷处，坐看云起时。")
        self.assertEqual(result["text"], "明月松间照，清泉石上流。")
        self.assertEqual(result["author"], "王维")
        self.assertEqual(result["source"], "山居秋暝")
        self.assertEqual([req["c"] for req in self.requests], ["i", "i"])
        self.assertNotEqual(*self.requests)

    async def test_repeated_duplicate_fails_without_looping(self):
        text = "行到水穷处，坐看云起时。"
        self.lines = [{"hitokoto": text}] * 3
        with self.assertRaises(ValueError):
            await daily_quote.next_quote(self.session, text)
        self.assertEqual(len(self.requests), 2)

    async def test_wrong_category_does_not_replace_poetry(self):
        self.lines = [{"hitokoto": "这条句子来自其他类别。", "type": "a"}]
        with self.assertRaises(ValueError):
            await daily_quote.poll_quote(self.session, daily_quote.URL)
