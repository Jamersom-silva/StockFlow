// Testes rápidos dos componentes independentes do DOM.
import test from 'node:test';
import assert from 'node:assert/strict';
import {AlertTracker} from '../src/main/resources/static/ui/alerts.js';
import {ApiClient,ApiError,RetrySlot,query} from '../src/main/resources/static/ui/api.js';

test('som por episódio novo ou aumento de prioridade, sem repetição',()=>{
  const tracker=new AlertTracker(),a={id:'alert-1',episode:1,state:'OPEN',severity:'ATTENTION'};
  assert.deepEqual(tracker.update([a]),[a]);
  assert.deepEqual(tracker.update([a]),[]);
  assert.deepEqual(tracker.update([{...a,severity:'PREVENTIVE'}]),[]);
  assert.equal(tracker.update([{...a,severity:'CRITICAL'}]).length,1);
  assert.equal(tracker.update([{...a,state:'ACKNOWLEDGED',severity:'EXPIRED'}]).length,0);
  assert.equal(tracker.update([{...a,state:'OPEN',episode:2}]).length,1);
});
test('tentativa incerta mantém Idempotency-Key e impede payload diferente',()=>{
  let n=0;const slot=new RetrySlot(()=>String(++n)),body={quantity:'3'};
  assert.equal(slot.key(body),'1');slot.finish(new ApiError(0,'rede'));assert.equal(slot.key(body),'1');
  assert.throws(()=>slot.key({quantity:'4'}),/sem confirmação/);
  slot.finish();assert.equal(slot.key({quantity:'4'}),'2');
});
const jwt=(sub,tenant)=>'header.'+Buffer.from(JSON.stringify({sub,tenant})).toString('base64url')+'.signature';
const response=(value,status=200)=>Response.json(value,{status});
test('401 renova sessão uma vez e repete pedido com mesma chave, sem cookie na API',async()=>{
  const calls=[],t1=jwt('user','tenant'),t2=jwt('user','tenant')+'2';
  const api=new ApiClient(async(path,options)=>{
    calls.push([path,options]);
    if(path.endsWith('/login'))return response({accessToken:t1});
    if(path.endsWith('/refresh'))return response({accessToken:t2});
    return calls.filter(c=>c[0].endsWith('/movements')).length===1?response({},401):response({id:'123'},201);
  });
  await api.login({email:'test'});
  assert.deepEqual(await api.request('/movements',{method:'POST',body:{quantity:'2'},idempotencyKey:'same'}),{id:'123'});
  assert.equal(calls.length,4);
  assert.equal(calls[1][1].credentials,'omit');
  assert.equal(calls[1][1].headers['Idempotency-Key'],calls[3][1].headers['Idempotency-Key']);
  assert.equal(calls[2][1].headers['X-StockFlow-UI'],'1');
  assert.equal(calls[2][1].credentials,'same-origin');
});
test('troca de empresa no refresh nunca repete uma mutação',async()=>{
  let business=0,expired=0;
  const api=new ApiClient(async(path)=>{
    if(path.endsWith('/login'))return response({accessToken:jwt('user','a')});
    if(path.endsWith('/refresh'))return response({accessToken:jwt('user','b')});
    business++;return response({},401);
  });
  api.onExpired=()=>expired++;
  await api.login({});
  await assert.rejects(api.request('/movements',{method:'POST',body:{quantity:'2'}}),/conta ativa mudou/);
  assert.equal(business,1);assert.equal(expired,1);assert.equal(api.token,null);
});
test('parâmetros vazios são omitidos sem perder zero',()=>assert.equal(query('/products',{page:0,q:'a b',empty:''}),'/products?page=0&q=a+b'));
