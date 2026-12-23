import unittest
from unittest.mock import Mock,patch
from types import SimpleNamespace

class MailLookup(unittest.TestCase):
    def test_readonly_window(self):
        from mydesk.dsh_mail import search_headers
        client=Mock()
        client.select.return_value=('OK',[])
        client.response.return_value=('UIDVALIDITY',[b'521'])
        client.uid.side_effect=[('OK',[b'7 8']),('OK',[
            (b'1 (UID 7 FLAGS ()',b'From: one@example.test\nSubject: Invoice 7\n'),
            (b'2 (UID 8 FLAGS ()',b'From: two@example.test\nSubject: Invoice 8\n')])]
        with patch('mydesk.dsh_mail.mail_connection') as connection:
            connection.return_value.__enter__.return_value=client
            result=search_headers({'username':'u','password':'p'},30)
        self.assertEqual([row['id'] for row in result['items']],['8','7'])
        client.select.assert_called_once_with('INBOX',readonly=True)
        self.assertIn('SINCE',client.uid.call_args_list[0].args)
        self.assertIn('BODY.PEEK',str(client.uid.call_args_list[1].args))
        self.assertEqual(result['items'][0]['validity'],'521')
        with self.assertRaises(ValueError):search_headers({},999)

    def test_approval_for_extracted_time(self):
        from mydesk.dsh_tools import TaskTools
        t=TaskTools(SimpleNamespace(tokens=[]),None,dict(context={},text='最近一个月有没有续费邮件，有的话提前三天提醒我'),{},None)
        self.assertIn('change_reminder',[r['name'] for r in t.schemas])
        self.assertTrue(t.requires_confirmation)
        for query in ['查最近一个月的续费邮件，阅读正文。如果有明确的续费日期，请在到期之前 3 天的上午 10 点提醒我服务器续费。',
                      '请找邮箱中的账单，如果有就帮我设置提醒']:
            t=TaskTools(SimpleNamespace(tokens=[]),None,dict(context={},text=query),{},None)
            self.assertIn('change_reminder',[r['name'] for r in t.schemas])
            self.assertTrue(t.requires_confirmation)
        n=TaskTools(SimpleNamespace(tokens=[]),None,dict(context={},text='如果有新邮件也不要提醒我'),{},None)
        self.assertNotIn('change_reminder',n.visible())
