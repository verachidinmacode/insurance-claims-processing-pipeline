"""Deterministic example LangGraph; never a final coverage determination."""
from typing import TypedDict, Any
from fastapi import FastAPI
from pydantic import BaseModel, Field
from langgraph.graph import StateGraph, START, END

class Claim(BaseModel):
    policy_id: str = Field(min_length=1, max_length=80)
    amount: float = Field(gt=0, le=1000000)
    service_code: str = Field(min_length=1, max_length=40)

class State(TypedDict, total=False):
    claim: dict[str, Any]
    extracted: dict[str, Any]
    result: dict[str, Any]

def extract(state: State):
    c = Claim(**state['claim'])
    return {'extracted': c.model_dump()}

def check(state: State):
    c=state['extracted']
    # Demo rules only; no customer policy lookup or actual adjudication.
    outcome = 'REVIEW' if c['amount'] > 1000 else 'PASSED_DEMO_CHECKS'
    return {'result': {'outcome':outcome,'policy_id':c['policy_id'],'amount':c['amount'],'service_code':c['service_code'],'note':'Demo rule only; human review required for coverage decisions.'}}

graph=StateGraph(State)
graph.add_node('extract_fields',extract)
graph.add_node('check_policy',check)
graph.add_edge(START,'extract_fields')
graph.add_edge('extract_fields','check_policy')
graph.add_edge('check_policy',END)
workflow=graph.compile()
app=FastAPI()
@app.post('/evaluate')
def evaluate(claim: Claim):
    return workflow.invoke({'claim':claim.model_dump()})['result']
