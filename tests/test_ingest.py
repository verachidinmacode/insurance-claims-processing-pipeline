import importlib.util
import json
import os
import sys
import types
import unittest
from unittest.mock import patch
from pathlib import Path

class Queue:
    def __init__(self): self.messages=[]
    def send_message(self, **kw): self.messages.append(kw)

class IngestionTest(unittest.TestCase):
    def test_s3_key_becomes_queue_message(self):
        queue=Queue()
        fake=types.SimpleNamespace(client=lambda name: queue)
        path=Path(__file__).resolve().parents[1]/'infra'/'ingest.py'
        spec=importlib.util.spec_from_file_location('ingest_test_module',path)
        module=importlib.util.module_from_spec(spec)
        with patch.dict(sys.modules, {'boto3':fake}), patch.dict(os.environ, {'QUEUE_URL':'test-queue'}):
            spec.loader.exec_module(module)
            claim='123e4567-e89b-12d3-a456-426614174000'
            module.handler({'Records':[{'s3':{'object':{'key':'incoming%2F'+claim+'.json'}}}]},None)
        self.assertEqual(len(queue.messages),1)
        self.assertEqual(queue.messages[0]['QueueUrl'],'test-queue')
        self.assertEqual(json.loads(queue.messages[0]['MessageBody']),{'claimId':claim,'key':'incoming/'+claim+'.json'})
    def test_invalid_id_is_not_queued(self):
        queue=Queue(); fake=types.SimpleNamespace(client=lambda name:queue)
        path=Path(__file__).resolve().parents[1]/'infra'/'ingest.py'
        spec=importlib.util.spec_from_file_location('ingest_invalid_test',path); module=importlib.util.module_from_spec(spec)
        with patch.dict(sys.modules,{'boto3':fake}),patch.dict(os.environ,{'QUEUE_URL':'test-queue'}):
            spec.loader.exec_module(module)
            with self.assertRaises(ValueError): module.handler({'Records':[{'s3':{'object':{'key':'incoming/not-a-uuid.json'}}}]},None)
        self.assertEqual(queue.messages,[])
if __name__=='__main__': unittest.main()
