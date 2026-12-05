import json
import os
import urllib.parse
import uuid
import boto3

sqs = boto3.client('sqs')
def handler(event, context):
    for record in event['Records']:
        key = urllib.parse.unquote_plus(record['s3']['object']['key'])
        if not key.startswith('incoming/') or not key.endswith('.json'):
            continue
        claim_id = key[len('incoming/'):-len('.json')]
        uuid.UUID(claim_id)
        sqs.send_message(QueueUrl=os.environ['QUEUE_URL'], MessageBody=json.dumps({'claimId':claim_id,'key':key}))
    return {'accepted': len(event['Records'])}
