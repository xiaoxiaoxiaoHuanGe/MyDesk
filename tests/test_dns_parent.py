import unittest
from unittest.mock import patch
from deploy.myagent import dns_provider as d

class ParentTests(unittest.TestCase):
    def test_reach_fourth_and_ignore_timeout(self):
        def read(parent,zone):
            if parent!='four': raise TimeoutError()
            return ['b','a']
        with patch.object(d,'parent_answer',side_effect=read):
            self.assertEqual(d.parent_consensus('example.com',['one','two','three','four']),['a','b'])

    def test_fail_closed(self):
        with patch.object(d,'parent_answer',side_effect=lambda p,z:[p]):
            with self.assertRaisesRegex(ValueError,'不一致'):
                d.parent_consensus('example.com',['one','two'])
        with patch.object(d,'parent_answer',side_effect=TimeoutError()):
            with self.assertRaises(ValueError):
                d.parent_consensus('example.com',['one','two'])
