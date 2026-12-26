// A API pública continua Bearer/API Key. O navegador usa cookie apenas nas rotas de sessão.
export class ApiError extends Error {
  constructor(status, message, code='') { super(message); this.status=status; this.code=code; }
}
const messages={400:'Confira os campos informados.',401:'A sessão expirou ou as credenciais são inválidas.',403:'Você não tem permissão para esta ação.',404:'Registro não encontrado.',409:'Conflito com o estado atual. Verifique o registro antes de tentar novamente.',413:'Arquivo ou solicitação acima do limite.',429:'Muitas solicitações. Aguarde um pouco.'};
async function read(response, as='json') {
  if (!response.ok) {
    let data={}; try { data=await response.json(); } catch {}
    throw new ApiError(response.status,data.detail||data.message||messages[response.status]||'Não foi possível concluir a solicitação.',data.code);
  }
  if(response.status===204) return null;
  return as==='blob'?response.blob():response.json();
}
function identity(token) {
  try {
    const raw=token.split('.')[1].replace(/-/g,'+').replace(/_/g,'/');
    const claims=JSON.parse(atob(raw));
    if(claims.sub&&claims.tenant) return claims.sub+':'+claims.tenant;
  } catch {}
  throw new ApiError(401,'Sessão inválida.');
}
export function query(path, params={}) {
  const qs=new URLSearchParams(Object.entries(params).filter(([,v])=>v!==undefined&&v!==null&&v!==''));
  return path+(qs.size?'?'+qs:'');
}
export class ApiClient {
  constructor(fetcher=globalThis.fetch.bind(globalThis), lock=fn=>globalThis.navigator?.locks?globalThis.navigator.locks.request('stockflow-ui-session',fn):fn()) {
    this.fetcher=fetcher; this.lock=lock; this.token=null; this.identity=null; this.epoch=0; this.refreshing=null; this.onExpired=()=>{};
  }
  clear() { this.token=null; this.identity=null; this.epoch++; }
  async call(path,options) {
    try { return await this.fetcher(path,{cache:'no-store',redirect:'error',...options}); }
    catch { throw new ApiError(0,'Não foi possível conectar ao StockFlow. Verifique a conexão.'); }
  }
  async session(action,body) {
    return read(await this.call('/ui/session/'+action,{method:'POST',credentials:'same-origin',
      headers:{'X-StockFlow-UI':'1',...(body?{'Content-Type':'application/json'}:{})},body:body?JSON.stringify(body):undefined}));
  }
  install(result, expected=null) {
    const current=identity(result.accessToken);
    if(expected&&current!==expected) {
      this.clear(); this.onExpired(); throw new ApiError(401,'A conta ativa mudou em outra aba. Entre novamente.');
    }
    this.token=result.accessToken;this.identity=current;
  }
  async login(body) {
    return this.lock(async()=>{this.clear();this.install(await this.session('login',body));});
  }
  async refresh(expected=this.identity) {
    if(this.refreshing) return this.refreshing;
    const epoch=this.epoch;
    const operation=this.lock(async()=>{
      if(epoch!==this.epoch)throw new ApiError(401,'Sessão alterada.');
      try {
        const result=await this.session('refresh');
        if(epoch!==this.epoch)throw new ApiError(401,'Sessão alterada.');
        this.install(result,expected);
      } catch(error) {
        if(error.status===401&&epoch===this.epoch) {this.clear();this.onExpired();}
        throw error;
      }
    });
    this.refreshing=operation;
    try {await operation;} finally {if(this.refreshing===operation)this.refreshing=null;}
  }
  async logout() { this.clear(); return this.lock(()=>this.session('logout')); }
  async acceptInvitation(body) {
    return read(await this.call('/api/v1/auth/invitations/accept',{method:'POST',credentials:'omit',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)}));
  }
  async request(path,{method='GET',body,as='json',idempotencyKey}={}) {
    if(!this.token)throw new ApiError(401,'Entre novamente.');
    const epoch=this.epoch, owner=this.identity, original=this.token;
    const send=()=>this.call('/api/v1'+path,{method,credentials:'omit',
      headers:{Authorization:'Bearer '+this.token,...(body!==undefined&&!(body instanceof FormData)?{'Content-Type':'application/json'}:{}),...(idempotencyKey?{'Idempotency-Key':idempotencyKey}:{})},
      body:body===undefined?undefined:body instanceof FormData?body:JSON.stringify(body)});
    const assertSession=()=>{if(epoch!==this.epoch||owner!==this.identity)throw new ApiError(401,'Sessão alterada.');};
    let response=await send();assertSession();
    if(response.status===401) {
      if(this.token===original)await this.refresh(owner);
      assertSession();response=await send();assertSession();
    }
    const result=await read(response,as);assertSession();return result;
  }
}
// Em caso de resposta incerta, repetir o mesmo payload conserva a chave; não duplica baixas.
export class RetrySlot {
  constructor(uuid=()=>globalThis.crypto.randomUUID()) {this.uuid=uuid;this.pending=null;}
  key(body) {
    const payload=JSON.stringify(body);
    if(this.pending&&this.pending.payload!==payload)throw new ApiError(409,'Existe uma operação sem confirmação. Repita os mesmos dados ou descarte a tentativa após consultar o histórico.');
    if(!this.pending)this.pending={payload,key:this.uuid()};
    return this.pending.key;
  }
  finish(error) {
    if(!error||(error.status>=400&&error.status<500&&error.status!==408&&error.status!==429&&error.status!==401))this.pending=null;
  }
  discard(){this.pending=null;}
}
