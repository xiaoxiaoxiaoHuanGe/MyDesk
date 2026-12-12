"""Stable destinations for actionable workbench items, without credentials."""
import hashlib
import json

def step_attention_token(state, item):
    run=state.get('wxstep_plan',{}).get('run') or {}
    job=state.get('wxstep') or {}
    # Identify the incident, rather than its title or the whole round. A retry
    # failing in the same round must be visible again after acknowledgement.
    identity=[item['id'],item['message'],job.get('id'),job.get('status'),
              run.get('current_job_id') if run.get('id')==item['id'] else None,
              run.get('pause_reason') if run.get('id')==item['id'] else None]
    return hashlib.sha256(json.dumps(identity,ensure_ascii=False).encode()).hexdigest()
def actionable_attention(state):
    servers={row['id']:row for row in state.get('feeds',{}).get('servers',{}).get('data',{}).get('items',[])}
    tasks={row['task_id']:row for row in state.get('tasks',[])}
    result={}
    for raw in state['attention']:
        item=dict(raw);kind=item['kind'];key=item['id']
        if kind in ('reminder','task','steps','network'):
            destination=dict(type=kind,id=key)
        elif kind=='server':
            row=servers.get(key,{})
            edit_source = row.get('error') and row.get('provider')!='local'
            destination=dict(type='settings' if edit_source else 'server',id=row.get('source_id',key) if edit_source else key,section='servers')
        elif kind=='integration' and key.startswith('mail.'):
            destination=dict(type='settings',section='mail',id=key[5:])
        elif kind=='integration' and key.startswith('github.'):
            destination=dict(type='settings',section='github',id=key[7:])
        else:
            destination=dict(type='settings',section={'notifications':'devices','servers':'servers','mail':'mail','network':'network'}.get(key,'github'),id='')
        item['destination']=destination
        item['priority']=0 if kind=='reminder' else 1 if kind=='steps' else 2 if kind=='task' else 3
        if kind=='steps':item['ack_token']=step_attention_token(state,item)
        if kind=='task' and key in tasks:
            task=tasks[key]
            incident=['task', key, task.get('event_id'), task.get('timestamp'), task.get('status'), item.get('message')]
            item['ack_token']=hashlib.sha256(json.dumps(incident).encode()).hexdigest()
        identity=(destination['type'],destination.get('section',''),destination['id'])
        result.setdefault(identity,item)
    return sorted(result.values(),key=lambda x:x['priority'])
