"""Submission load generator; run only against a demo environment you control."""
import argparse
import concurrent.futures
import json
import statistics
import time
import urllib.request

parser=argparse.ArgumentParser()
parser.add_argument('--url',default='http://127.0.0.1:8080/claims')
parser.add_argument('--count',type=int,default=100)
parser.add_argument('--workers',type=int,default=10)
args=parser.parse_args()
if args.count<1 or args.workers<1: parser.error('count and workers must be positive')
payload=json.dumps({'policy_id':'DEMO-001','amount':250,'service_code':'CONSULT'}).encode()
def submit(_):
    start=time.perf_counter()
    try:
        req=urllib.request.Request(args.url,data=payload,headers={'Content-Type':'application/json'},method='POST')
        with urllib.request.urlopen(req,timeout=15) as response:
            return response.status==202, (time.perf_counter()-start)*1000
    except Exception:
        return False,(time.perf_counter()-start)*1000
start=time.perf_counter()
with concurrent.futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
    results=list(pool.map(submit,range(args.count)))
elapsed=time.perf_counter()-start
success=sum(ok for ok,_ in results)
latencies=sorted(ms for _,ms in results)
p95=latencies[min(len(latencies)-1,int(0.95*len(latencies)))]
print(json.dumps({'requests':args.count,'accepted':success,'failed':args.count-success,'elapsed_seconds':round(elapsed,2),'accepted_per_second':round(success/elapsed,2),'latency_ms_median':round(statistics.median(latencies),2),'latency_ms_p95':round(p95,2)},indent=2))
