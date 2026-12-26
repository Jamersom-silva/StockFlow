import {ApiClient,ApiError,RetrySlot,query} from './api.js';
import {AlertTracker,AlertSound} from './alerts.js';
import {$,el,replace,field,input,select,options,button,panel,empty,loading,notice,badge,table,cell,pager,isoDate,localDate,civilToday} from './dom.js';

// Estado da interface é isolado da API e descartado sempre que a sessão muda.
const api=new ApiClient(), sound=new AlertSound();
let me=null,company=null,view='home',generation=0,alertCount=null,tracker=new AlertTracker(),timer=null,scanPending=null,toastTimer;
let cache=new Map(),urls=new Set(),slots={movement:new RetrySlot(),inspection:new RetrySlot()};
const roles={OWNER:'Proprietário',MANAGER:'Gestor',OPERATOR:'Operador',VIEWER:'Consulta'};
const sections=[['home','Visão geral','⌂'],['products','Produtos','▦'],['stock','Estoque','▤'],['inspections','Conferências','✓'],['alerts','Alertas','!'],['reports','Relatórios','▧']];
const severity={PREVENTIVE:'Preventivo',ATTENTION:'Atenção',URGENT:'Urgente',CRITICAL:'Crítico',EXPIRED:'Vencido'};
const stateLabels={OPEN:'Aberto',ACKNOWLEDGED:'Reconhecido',RESOLVED:'Resolvido'};
const tracking={NONE:'Sem lote',LOT:'Por lote',EXPIRY:'Lote e validade'};
const movements={IN:'Entrada',OUT:'Saída',ADJUST:'Ajuste',TRANSFER:'Transferência',DISCARD:'Descarte',REVERSAL:'Reversão'};
const manager=()=>['OWNER','MANAGER'].includes(me?.role);
const writer=()=>me&&me.role!=='VIEWER';
const allowed=id=>id!=='reports'||me?.role!=='OPERATOR';
const list=(path,params={})=>api.request(query(path,{size:20,...params}));
const timestamp=t=>localDate(t,company?.timeZone);
function failure(error){return error?.message||'Não foi possível concluir a operação.';}
function toast(text,kind='') {
  clearTimeout(toastTimer);const node=$('toast');node.className='toast '+kind;node.textContent=text;node.hidden=false;
  toastTimer=setTimeout(()=>node.hidden=true,6500);
}
function releaseImages(){urls.forEach(u=>URL.revokeObjectURL(u));urls.clear();}
function reset() {
  clearInterval(timer);timer=null;scanPending=null;generation++;releaseImages();cache.clear();
  me=null;company=null;tracker=new AlertTracker();alertCount=null;sound.disable();
  slots={movement:new RetrySlot(),inspection:new RetrySlot()};
  replace($('main'));replace($('navigation'));$('workspace').hidden=true;$('toast').hidden=true;
  $('sound-toggle').textContent='Ativar som';$('sound-toggle').setAttribute('aria-pressed','false');
}
function auth(message='',kind='') {
  reset();$('boot').hidden=true;$('auth').hidden=false;
  $('auth-message').textContent=message;$('auth-message').className='message '+kind;
}
const channel=typeof BroadcastChannel==='function'?new BroadcastChannel('stockflow-ui'):null;
channel?.addEventListener('message',()=>{api.clear();auth('A sessão foi alterada em outra aba. Entre novamente.','warning');});
api.onExpired=()=>auth('Sua sessão expirou. Entre novamente.','warning');
function pendingLogout(value) {
  try {if(value!==undefined)sessionStorage.setItem('stockflow-logout-pending',value?'1':'0');return sessionStorage.getItem('stockflow-logout-pending')==='1';}
  catch {return false;}
}
async function signOut(){
  pendingLogout(true);auth('Encerrando sessão…');
  try {await api.logout();pendingLogout(false);channel?.postMessage('logout');auth('Sessão encerrada.','success');$('logout-retry').hidden=true;}
  catch(e){auth('Sessão local encerrada, mas não foi possível revogar a sessão no servidor. Tente novamente.','warning');$('logout-retry').hidden=false;}
}
async function start(){
  const [profile,business]=await Promise.all([api.request('/me'),api.request('/company')]);
  me=profile;company=business;
  $('company-name').textContent=company.name;$('role-name').textContent=roles[me.role]||me.role;$('user-email').textContent=me.email;
  $('auth').hidden=true;$('boot').hidden=true;$('workspace').hidden=false;$('logout-retry').hidden=true;
  go('home');void scan();timer=setInterval(scan,60000);
}
function formBusy(form,fn,onError){
  form.addEventListener('submit',async e=>{
    e.preventDefault();if(form.dataset.busy)return;form.dataset.busy='1';
    const controls=[...form.querySelectorAll('button,input,select,textarea')].filter(n=>!n.disabled);
    controls.forEach(n=>n.disabled=true);
    try{await fn();}catch(error){onError(error);}
    finally{delete form.dataset.busy;controls.forEach(n=>n.disabled=false);}
  });
}
formBusy($('login-form'),async()=>{
  await api.login({companyId:$('company-id').value.trim(),email:$('email').value.trim(),password:$('password').value});
  $('password').value='';pendingLogout(false);channel?.postMessage('login');await start();
},e=>{$('password').value='';$('auth-message').textContent=failure(e);$('auth-message').className='message error';});
formBusy($('invite-form'),async()=>{
  await api.acceptInvitation({inviteToken:$('invite-token').value.trim(),password:$('invite-password').value});
  $('invite-form').reset();$('invite-toggle').click();$('auth-message').textContent='Convite aceito. Entre com seu e-mail, senha e código da empresa.';$('auth-message').className='message success';
},e=>{$('invite-password').value='';$('auth-message').textContent=failure(e);$('auth-message').className='message error';});
$('invite-toggle').addEventListener('click',()=>{
  const inviting=$('invite-form').hidden;$('invite-form').hidden=!inviting;$('login-form').hidden=inviting;
  $('auth-heading').textContent=inviting?'Aceitar convite':'Entrar';$('auth-intro').textContent=inviting?'Use o código entregue pelo administrador.':'Acesse a empresa com suas credenciais.';
  $('invite-toggle').textContent=inviting?'Voltar ao login':'Recebi um convite';$('auth-message').textContent='';
});
$('logout').onclick=signOut;$('mobile-logout').onclick=signOut;$('logout-retry').onclick=signOut;
$('sound-toggle').onclick=async()=>{
  try{
    if(sound.enabled){sound.disable();$('sound-toggle').textContent='Ativar som';}
    else {await sound.enable();$('sound-toggle').textContent='Desativar som';toast('Som de alerta ativado. Mantenha esta aba aberta.');}
    $('sound-toggle').setAttribute('aria-pressed',String(sound.enabled));
  }catch(e){toast(failure(e),'error');}
};
function navigation(){
  replace($('navigation'),...sections.filter(([id])=>allowed(id)).map(([id,name,icon])=>
    el('button',{type:'button',class:'nav-btn'+(view===id?' active':''),'aria-current':view===id?'page':null,onclick:()=>go(id)},
      el('span',{class:'nav-icon','aria-hidden':'true'},icon),el('span',{},name),
      id==='alerts'&&alertCount!==null?el('span',{class:'nav-count','aria-label':alertCount+' alertas abertos'},alertCount):null)));
}
async function scan(){
  if(!me||scanPending)return scanPending;
  const epoch=api.epoch;
  const job=(async()=>{
    try{
      const first=await list('/alerts',{state:'OPEN',size:100}),all=[...first.items];
      for(let page=1;page<Math.min(10,Math.ceil(first.totalElements/100));page++)all.push(...(await list('/alerts',{state:'OPEN',size:100,page})).items);
      if(epoch!==api.epoch||!me)return;
      alertCount=first.totalElements;navigation();
      const text=alertCount>1000?'Mais de 1.000 alertas; consulte a lista.':'Alertas atualizados';
      replace($('connection'),el('span',{class:'dot ok'}),el('span',{},text));
      const fresh=tracker.update(all);
      if(fresh.length){$('sound-status').textContent=fresh.length+' alerta(s) novo(s) ou agravado(s).';
        if(sound.enabled){const played=sound.play();toast(fresh.length+' alerta(s) novo(s) ou agravado(s).'+(played?'':' Som suspenso pelo navegador.'));}}
    }catch(e){if(epoch===api.epoch&&me)replace($('connection'),el('span',{class:'dot off'}),el('span',{},'Alertas sem atualização'));}
  })();
  scanPending=job;try{await job;}finally{if(scanPending===job)scanPending=null;}
}
document.addEventListener('visibilitychange',()=>{if(!document.hidden)void scan();});
async function go(id,params={}){
  if(!me||!allowed(id))return;
  view=id;const token=++generation;releaseImages();navigation();
  $('page-title').textContent=sections.find(s=>s[0]===id)[1];
  const host=el('div',{class:'view-stack'},loading());replace($('main'),host);
  try {await ({home:dashboard,products:products,stock:stock,inspections:inspections,alerts:alerts,reports:reports})[id](host,params,token);}
  catch(e){if(token===generation)replace(host,notice(failure(e),'error'),button('Tentar novamente',()=>go(id,params)));}
}
function cached(path){
  if(!cache.has(path)){const promise=api.request(path).catch(e=>{if(cache.get(path)===promise)cache.delete(path);throw e;});cache.set(path,promise);}
  return cache.get(path);
}
async function allPages(path,params={}){
  const first=await list(path,{...params,size:100}),items=[...first.items];
  // Mantém a consulta paginada; evita carregar todo o catálogo em um único request.
  for(let page=1;page<Math.ceil(first.totalElements/100);page++)items.push(...(await list(path,{...params,size:100,page})).items);
  return items;
}
async function names(rows){
  const locations=await cachedLocations();
  const variants=new Map(),products=new Map(),batches=new Map();
  await Promise.all([...new Set(rows.map(r=>r.variantId).filter(Boolean))].map(async id=>variants.set(id,await cached('/variants/'+id))));
  await Promise.all([...new Set([...variants.values()].map(v=>v.productId))].map(async id=>products.set(id,await cached('/products/'+id))));
  await Promise.all([...new Set(rows.map(r=>r.batchId).filter(Boolean))].map(async id=>batches.set(id,await cached('/batches/'+id))));
  return r=>{const v=variants.get(r.variantId),p=products.get(v?.productId),b=batches.get(r.batchId);return {v,p,b,product:p?.name||'—',location:locations.find(l=>l.id===r.locationId)?.name||'—'};};
}
async function cachedLocations(){
  if(!cache.has('locations')){const p=allPages('/locations').catch(e=>{cache.delete('locations');throw e;});cache.set('locations',p);}
  return cache.get('locations');
}
function image(p,token){
  const wrapper=el('div',{class:'product-image'},el('span',{'aria-hidden':'true'},p?.name?.slice(0,1).toUpperCase()||'•'));
  if(p?.imageAvailable) api.request('/products/'+p.id+'/image',{as:'blob'}).then(blob=>{
    if(token!==generation)return;const url=URL.createObjectURL(blob);urls.add(url);
    replace(wrapper,el('img',{src:url,alt:'Foto de '+p.name,loading:'lazy'}));
  }).catch(()=>{});
  return wrapper;
}
function metric(name,value,caption,kind=''){return el('div',{class:'metric '+kind},el('span',{class:'metric-name'},name),el('strong',{class:'metric-number'},value),el('span',{class:'metric-caption'},caption));}
async function dashboard(host,params,token){
  const [prods,open,critical,expired]=await Promise.all([list('/products',{size:1}),list('/alerts',{state:'OPEN',size:5}),list('/alerts',{state:'OPEN',severity:'CRITICAL',size:1}),list('/alerts',{state:'OPEN',severity:'EXPIRED',size:1})]);
  const lookup=await names(open.items);
  replace(host,el('section',{class:'hero'},el('div',{},el('h2',{},'Sua operação em dia'),el('p',{},'Acompanhe estoques, conferências e produtos que precisam de atenção.')),writer()?button('Nova conferência',()=>go('inspections',{form:true}),'primary'):null),
    el('div',{class:'metrics'},metric('Produtos',prods.totalElements,'Catálogo cadastrado'),metric('Alertas abertos',open.totalElements,'Aguardando atenção'),metric('Críticos',critical.totalElements,'Prioridade alta','warning'),metric('Vencidos',expired.totalElements,'Requer conferência','danger')),
    panel('Alertas abertos','Confira os produtos e lotes diretamente na operação.',button('Ver todos',()=>go('alerts')),open.items.length?alertTable(open.items,lookup,token,false):empty('Nenhum alerta aberto no momento.')),
    panel('Ações rápidas','',null,el('div',{class:'section-actions'},manager()?button('Cadastrar produto',()=>go('products',{create:true}),'primary'):null,writer()?button('Registrar movimento',()=>go('stock',{form:true})):null,button('Consultar estoque',()=>go('stock')),allowed('reports')?button('Exportar relatório',()=>go('reports')):null)),
    notice('O som depende de sua autorização e funciona enquanto a página estiver aberta. Os alertas também ficam registrados na API.'));
}
function searchForm(value,submit,label='Buscar por nome, SKU ou código de barras'){
  const q=input({type:'search',value,placeholder:label,'aria-label':label,maxlength:160});
  const form=el('form',{class:'filters'},q,el('button',{type:'submit',class:'btn secondary'},'Buscar'));
  form.addEventListener('submit',e=>{e.preventDefault();submit(q.value.trim());});return form;
}
function submitButton(label){return el('button',{type:'submit',class:'btn primary'},label);}
function bindForm(form,fn){const msg=el('div',{class:'message',role:'status'});form.append(msg);formBusy(form,async()=>{msg.textContent='';await fn();},e=>{msg.textContent=failure(e);msg.className='message error';});}
function checkbox(label,checked=false){const node=input({type:'checkbox',checked});return [node,el('label',{class:'check-field'},node,label)];}
function photoInput(){return input({type:'file',accept:'image/jpeg,image/png',capture:'environment'});}
async function upload(product,file){
  if(!file)return;
  if(!['image/jpeg','image/png'].includes(file.type)||file.size>5*1024*1024)throw new ApiError(400,'Selecione uma foto JPG ou PNG de até 5 MiB.');
  const data=new FormData();data.append('file',file);return api.request('/products/'+product+'/image',{method:'PUT',body:data});
}
// Catálogo: a foto é uma operação separada; falha de upload nunca cria outro produto.
async function products(host,p,token){
  if(p.create&&manager()){replace(host,await productForm());return;}
  if(p.id){
    const product=await api.request('/products/'+p.id);
    replace(host,productDetail(product,token));return;
  }
  const data=await list('/products',{q:p.q,page:p.page||0});
  const rows=data.items.map(product=>[el('div',{class:'product-cell'},image(product,token),cell(product.name,product.variants.map(v=>v.sku).join(', '))),tracking[product.trackingMode],product.stockManaged?'Controlado':'Somente conferência',badge(product.active?'Ativo':'Inativo',product.active?'success':'neutral'),button('Abrir',()=>go('products',{id:product.id}),'secondary small')]);
  replace(host,panel('Catálogo de produtos','Pesquise pelo nome, SKU ou código de barras.',manager()?button('Cadastrar produto',()=>go('products',{create:true}),'primary'):null,
    searchForm(p.q||'',q=>go('products',{q})),rows.length?table(['Produto','Rastreio','Estoque','Situação',''],rows):empty('Nenhum produto encontrado.'),pager(data,page=>go('products',{...p,page}))));
}
async function productForm(){
  const categories=await allPages('/categories'),name=input({required:true,maxlength:160}),description=el('textarea',{maxlength:2000,rows:2}),
    category=select([['','Sem categoria'],...categories.filter(c=>c.active).map(c=>[c.id,c.name])]),
    sku=input({required:true,maxlength:80}),barcode=input({maxlength:80}),unit=input({required:true,maxlength:24,value:'un'}),
    mode=select(Object.entries(tracking),{value:'EXPIRY'}),photo=photoInput(),[stockManaged,stockField]=checkbox('Controlar saldo de estoque',true),[fractional,fractionField]=checkbox('Permitir quantidade fracionada');
  const form=el('form',{class:'form-grid'},field('Nome do produto',name),field('Categoria',category),field('Descrição',description,'','wide'),
    field('SKU',sku,'Código interno único.'),field('Código de barras',barcode,'Opcional.'),field('Unidade de medida',unit,'Ex.: un, kg, m, L.'),field('Rastreabilidade',mode),stockField,fractionField,
    field('Foto do produto',photo,'JPG ou PNG, máximo 5 MiB.','wide'),el('div',{class:'form-actions'},button('Cancelar',()=>go('products')),submitButton('Salvar produto')));
  bindForm(form,async()=>{
    const file=photo.files[0];
    const saved=await api.request('/products',{method:'POST',body:{name:name.value.trim(),description:description.value.trim()||null,categoryId:category.value||null,stockManaged:stockManaged.checked,trackingMode:mode.value,
      initialVariant:{sku:sku.value.trim(),barcode:barcode.value.trim()||null,baseUnit:unit.value.trim(),fractionalAllowed:fractional.checked}}});
    cache.clear();try{await upload(saved.id,file);toast('Produto cadastrado.','success');}catch(e){toast('Produto salvo. Foto não enviada: '+failure(e),'warning');}
    go('products',{id:saved.id});
  });
  return panel('Cadastrar produto','Escolha o modo de rastreio de acordo com o tipo de comércio.',button('Voltar',()=>go('products')),form);
}
function productDetail(p,token){
  const photo=photoInput(),name=input({value:p.name,maxlength:160,required:true}),description=el('textarea',{maxlength:2000,rows:3},p.description||'');
  const edit=el('form',{class:'form-grid'},field('Nome',name),field('Descrição',description),el('div',{class:'form-actions'},submitButton('Salvar alterações')));
  bindForm(edit,async()=>{await api.request('/products/'+p.id,{method:'PATCH',body:{name:name.value.trim(),description:description.value.trim()||null}});cache.clear();toast('Produto atualizado.');go('products',{id:p.id});});
  const photoForm=el('form',{class:'form-stack'},field('Nova foto',photo,'JPG/PNG, até 5 MiB.'),submitButton('Enviar foto'));
  bindForm(photoForm,async()=>{if(!photo.files[0])throw new ApiError(400,'Selecione um arquivo.');await upload(p.id,photo.files[0]);cache.clear();toast('Foto atualizada.');go('products',{id:p.id});});
  return el('div',{class:'view-stack'},panel(p.name,tracking[p.trackingMode]+' · '+(p.stockManaged?'Saldo controlado':'Somente conferência'),button('Voltar ao catálogo',()=>go('products')),
    el('div',{class:'product-detail'},image(p,token),el('div',{},el('p',{},p.description||'Sem descrição.'),badge(p.active?'Ativo':'Inativo'),el('p',{class:'muted'},'Variantes cadastradas: '+p.variants.length))),
    table(['SKU','Código de barras','Unidade','Fracionado'],p.variants.map(v=>[v.sku,v.barcode||'—',v.baseUnit,v.fractionalAllowed?'Sim':'Não'])),
    el('div',{class:'section-actions'},writer()?button('Conferir produto',()=>go('inspections',{form:true,variantId:p.variants[0]?.id}),'primary'):null,p.stockManaged&&writer()?button('Movimentar estoque',()=>go('stock',{form:true,variantId:p.variants[0]?.id})):null)),
    manager()?panel('Editar cadastro','',null,edit):null,manager()?panel('Foto do produto','',null,photoForm,p.imageAvailable?button('Remover foto',async()=>{if(!confirm('Remover a foto deste produto?'))return;try{await api.request('/products/'+p.id+'/image',{method:'DELETE'});cache.clear();go('products',{id:p.id});}catch(e){toast(failure(e),'error');}},'danger'):null):null);
}

// Seletor reutilizável: busca paginada por produto e seleção explícita da variante/lote.
async function itemPicker(params,{managed,inspection,type}){
  const locations=(await cachedLocations()).filter(l=>l.active),
    location=select([['','Selecione'],...locations.map(l=>[l.id,l.name])],{required:true,value:params.locationId||locations[0]?.id||''}),
    destination=select([['','Selecione'],...locations.map(l=>[l.id,l.name])]),
    search=input({type:'search',placeholder:'Nome, SKU ou código de barras','aria-label':'Pesquisar produto'}),
    variant=select([['','Selecione']],{required:true}),batch=select([['','Selecione']]),
    productInfo=el('p',{class:'hint'}),batchArea=el('div',{class:'form-grid wide'}),batchPager=el('div',{class:'pagination'}),
    lookupMessage=el('p',{class:'message',role:'status'}),variants=new Map();
  let selected=null,batchPage=0,productPage=0,revision=0,busy=false;
  const batchCode=input({maxlength:80}),expiry=input({type:'date'}),batchCreate=el('div',{class:'form-grid wide',hidden:true});
  const batchField=field('Lote',batch,'Use o lote físico correspondente à mercadoria.');
  const newBatchBtn=button('Novo lote',()=>{batchCreate.hidden=!batchCreate.hidden;});
  const createBtn=button('Cadastrar lote',async()=>{
    if(!selected||!batchCode.value.trim()){toast('Informe o produto e o código do lote.','error');return;}
    if(selected.p.trackingMode==='EXPIRY'&&!expiry.value){toast('Informe a validade do lote.','error');return;}
    createBtn.disabled=true;
    try{
      const b=await api.request('/batches',{method:'POST',body:{variantId:selected.v.id,lotCode:batchCode.value.trim(),expiresOn:expiry.value||null}});
      cache.clear();batchCreate.hidden=true;batchCode.value='';expiry.value='';await loadBatches(0,b.id);toast('Lote cadastrado.');
    }catch(e){toast(failure(e),'error');}finally{createBtn.disabled=false;}
  },'primary');
  batchCreate.append(field('Código do lote',batchCode),field('Data de validade',expiry),createBtn);
  batchArea.append(batchField,newBatchBtn,batchPager,batchCreate);
  const productPager=el('div',{class:'pagination'});
  function updateRequirements(){
    const mode=selected?.p.trackingMode;
    batchArea.hidden=!mode||mode==='NONE';batch.required=!!mode&&mode!=='NONE'&&(inspection||type?.value!=='OUT'||mode!=='EXPIRY');
    newBatchBtn.hidden=!writer();expiry.disabled=mode!=='EXPIRY';if(expiry.disabled)expiry.value='';
  }
  async function loadBatches(page=0,preferred=''){
    const current=selected,r=++revision;batchPage=page;
    options(batch,[['','Selecione o lote']]);replace(batchPager);
    if(!current||current.p.trackingMode==='NONE'){batch.disabled=false;busy=false;updateRequirements();return;}
    batch.disabled=true;busy=true;
    try{
      const data=await list('/batches',{variantId:current.v.id,page,size:20});
      if(r!==revision)return;
      const records=[...data.items];
      if(preferred&&!records.some(b=>b.id===preferred)){
        const b=await api.request('/batches/'+preferred);
        if(r!==revision)return;if(b.variantId===current.v.id)records.unshift(b);
      }
      options(batch,[['',!inspection&&type?.value==='OUT'&&current.p.trackingMode==='EXPIRY'?'Automático (FEFO)':'Selecione o lote'],
        ...records.map(b=>[b.id,b.lotCode+(b.expiresOn?' · '+isoDate(b.expiresOn):'')])],preferred);
      replace(batchPager,pager(data,next=>loadBatches(next).catch(e=>toast(failure(e),'error'))));
    }finally{if(r===revision){batch.disabled=false;busy=false;updateRequirements();}}
  }
  async function pick(preferredBatch=''){
    selected=variants.get(variant.value)||null;batchCreate.hidden=true;batchCode.value='';expiry.value='';
    productInfo.textContent=selected?selected.p.name+' · '+tracking[selected.p.trackingMode]+' · Unidade: '+selected.v.baseUnit+(selected.v.fractionalAllowed?' (fracionável)':' (inteira)'):'Selecione uma variante.';
    updateRequirements();await loadBatches(0,preferredBatch);
  }
  async function searchProducts(page=0,preferred=''){
    const r=++revision;productPage=page;variant.disabled=true;busy=true;selected=null;
    try{
      const data=await list('/products',{q:search.value.trim(),page,size:20});
      const records=[...data.items];
      if(preferred&&!records.some(p=>p.variants.some(v=>v.id===preferred))){
        const v=await api.request('/variants/'+preferred),p=await api.request('/products/'+v.productId);records.unshift({...p,variants:p.variants.some(i=>i.id===v.id)?p.variants:[...p.variants,v]});
      }
      if(r!==revision)return;
      variants.clear();for(const p of records)if(p.active&&(!managed||p.stockManaged))for(const v of p.variants)if(v.active)variants.set(v.id,{p,v});
      options(variant,[['','Selecione uma variante'],...[...variants].map(([id,{p,v}])=>[id,p.name+' · '+v.sku])],preferred);
      replace(productPager,pager(data,next=>searchProducts(next).catch(e=>toast(failure(e),'error'))));
      lookupMessage.textContent=variants.size?'':'Nenhuma variante ativa nesta página. Tente outra busca.';
      await pick(preferred?params.batchId:'');
    }finally{variant.disabled=false;if(r===revision)busy=false;}
  }
  variant.addEventListener('change',()=>pick().catch(e=>toast(failure(e),'error')));
  type?.addEventListener('change',()=>{updateRequirements();loadBatches(batchPage,batch.value).catch(e=>toast(failure(e),'error'));});
  search.addEventListener('keydown',e=>{if(e.key==='Enter'){e.preventDefault();searchProducts().catch(e=>toast(failure(e),'error'));}});
  const node=el('div',{class:'form-grid wide'},el('div',{class:'field wide'},field('Pesquisar produto',search),button('Pesquisar',()=>searchProducts().catch(e=>toast(failure(e),'error'))),productPager,lookupMessage),
    field('Produto / variante',variant),field('Local de estoque',location),el('div',{class:'wide'},productInfo),batchArea);
  if(!inspection)node.append(field('Local de destino',destination,'Somente em transferências.'));
  await searchProducts(productPage,params.variantId||'');
  return {node,location,destination,variant,batch,get selected(){return selected;},validate(){
    if(!selected||busy||!location.value)throw new ApiError(400,'Aguarde a busca e selecione a variante e o local.');
    if(batch.required&&!batch.value)throw new ApiError(400,'Selecione o lote.');
  }};
}
function quantityField(value=''){return input({type:'text',inputmode:'decimal',required:true,maxlength:24,value,placeholder:'Ex.: 10 ou 1,250'});}
function decimal(node,allowZero=false){
  const text=node.value.trim().replace(',','.');
  if(!/^(0|[1-9]\d{0,12})(\.\d{1,6})?$/.test(text)||(!allowZero&&!/[1-9]/.test(text)))throw new ApiError(400,'Informe uma quantidade '+(allowZero?'': 'maior que zero ')+'com até 13 dígitos inteiros e 6 casas decimais.');
  return text;
}
async function idempotent(kind,path,body){
  const slot=slots[kind],key=slot.key(body);
  try {const value=await api.request(path,{method:'POST',body,idempotencyKey:key});slot.finish();return value;}
  catch(e){slot.finish(e);throw e;}
}
function clearRetry(kind){return button('Descartar tentativa pendente',()=>{if(confirm('Confira o histórico antes de descartar. A operação anterior pode ter sido concluída no servidor. Continuar?')){slots[kind].discard();toast('Tentativa pendente descartada.');}},'ghost');}
async function movementForm(params){
  const types=Object.entries(movements).filter(([k])=>k!=='REVERSAL'&&(manager()||!['ADJUST','DISCARD'].includes(k))),
    type=select(types,{value:'IN'}),picker=await itemPicker(params,{managed:true,inspection:false,type}),
    qty=quantityField(),reason=el('textarea',{required:true,maxlength:500,rows:2}),
    direction=select([['INCREASE','Aumentar saldo'],['DECREASE','Diminuir saldo']]),directionField=field('Direção do ajuste',direction);
  function update(){picker.destination.parentElement.hidden=type.value!=='TRANSFER';picker.destination.required=type.value==='TRANSFER';directionField.hidden=type.value!=='ADJUST';}
  type.addEventListener('change',update);update();
  const form=el('form',{class:'form-grid'},field('Tipo de movimento',type),directionField,picker.node,field('Quantidade',qty),field('Motivo',reason,'','wide'),
    el('div',{class:'form-actions'},clearRetry('movement'),button('Cancelar',()=>go('stock')),submitButton('Registrar movimento')));
  bindForm(form,async()=>{
    picker.validate();const body={type:type.value,variantId:picker.variant.value,locationId:picker.location.value,batchId:picker.batch.value||null,quantity:decimal(qty),reason:reason.value.trim()};
    if(type.value==='TRANSFER')body.destinationLocationId=picker.destination.value;
    if(type.value==='ADJUST')body.adjustmentDirection=direction.value;
    if(!confirm('Confirma o movimento? Ele altera o saldo do estoque.'))return;
    await idempotent('movement','/movements',body);toast('Movimento registrado.');void scan();go('stock');
  });
  return panel('Registrar movimento','Entradas, saídas e ajustes modificam o saldo. Para contar fisicamente sem alterar o saldo, use Conferências.',button('Voltar',()=>go('stock')),form);
}
async function stock(host,p){
  if(p.form&&writer()){replace(host,await movementForm(p));return;}
  const [positions,history]=await Promise.all([list('/inventory',{page:p.page||0}),list('/movements',{page:p.historyPage||0})]);
  const lookup=await names(positions.items);
  const rows=positions.items.map(r=>{const n=lookup(r);return [cell(n.product,n.v?.sku),n.location,cell(n.b?.lotCode||'—',isoDate(n.b?.expiresOn)),r.quantity+' '+(n.v?.baseUnit||''),timestamp(r.updatedAt)];});
  replace(host,panel('Saldo atual','Saldo registrado no sistema, por produto, local e lote.',writer()?button('Registrar movimento',()=>go('stock',{form:true}),'primary'):null,
    rows.length?table(['Produto','Local','Lote / validade','Saldo','Atualizado'],rows):empty('Nenhuma posição de estoque cadastrada.'),pager(positions,page=>go('stock',{...p,page}))),
    panel('Histórico de movimentos','Registro de entradas, saídas, ajustes, descartes e transferências.',null,
      history.items.length?table(['Data','Tipo','Motivo','Linhas'],history.items.map(r=>[timestamp(r.occurredAt),movements[r.type]||r.type,r.reason,r.lines.length])):empty('Nenhum movimento registrado.'),pager(history,historyPage=>go('stock',{...p,historyPage}))));
}
async function inspectionForm(params){
  const picker=await itemPicker(params,{managed:false,inspection:true}),qty=quantityField(),notes=el('textarea',{maxlength:500,rows:3});
  const form=el('form',{class:'form-grid'},picker.node,field('Quantidade observada',qty,'Informe zero quando não houver unidades físicas.'),field('Observação',notes,'Opcional.'),
    el('div',{class:'form-actions'},clearRetry('inspection'),button('Cancelar',()=>go('inspections')),submitButton('Salvar conferência')));
  bindForm(form,async()=>{
    picker.validate();await idempotent('inspection','/inspections',{variantId:picker.variant.value,locationId:picker.location.value,batchId:picker.batch.value||null,observedQuantity:decimal(qty,true),notes:notes.value.trim()});
    toast('Conferência salva. O saldo de estoque não foi alterado.');void scan();go('inspections');
  });
  return panel('Nova conferência física','Registre a quantidade encontrada nas prateleiras e o lote. Uma contagem não é uma saída de estoque.',button('Voltar',()=>go('inspections')),form);
}
async function inspections(host,p){
  if(p.form&&writer()){replace(host,await inspectionForm(p));return;}
  const data=await list('/inspections',{page:p.page||0}),lookup=await names(data.items);
  replace(host,notice('As conferências funcionam mesmo quando a loja utiliza outro PDV ou não mantém saldo integrado. O alerta de validade usa as evidências registradas.'),
    panel('Histórico de conferências','Quantidades observadas pela equipe.',writer()?button('Nova conferência',()=>go('inspections',{form:true}),'primary'):null,
      data.items.length?table(['Produto','Local','Lote / validade','Observado','Data','Observação'],data.items.map(r=>{const n=lookup(r);return [cell(n.product,n.v?.sku),n.location,cell(n.b?.lotCode||'—',isoDate(n.b?.expiresOn)),r.observedQuantity+' '+(n.v?.baseUnit||''),timestamp(r.observedAt),r.notes||'—'];})):empty('Nenhuma conferência registrada.'),pager(data,page=>go('inspections',{page}))));
}
function alertTable(rows,lookup,token,actions=true){
  return table(['Produto','Prioridade','Local / lote','Validade','Saldo / observado','Situação',...(actions?['Ações']:[])],rows.map(r=>{
    const n=lookup(r);
    return [el('div',{class:'product-cell'},image(n.p,token),cell(n.product,n.v?.sku)),badge(r.type==='LOW_STOCK'?'Estoque baixo':severity[r.severity],r.type==='LOW_STOCK'?'low_stock':r.severity.toLowerCase()),cell(n.location,n.b?.lotCode||'Sem lote'),isoDate(r.expiresOn),
      cell((r.recordedQuantity??'—')+' / '+(r.observedQuantity??'—'),r.stale?'Conferência desatualizada':''),badge(stateLabels[r.state],r.state==='OPEN'?'urgent':'neutral'),
      ...(actions?[el('div',{class:'section-actions'},writer()&&r.state!=='RESOLVED'?button('Conferir',()=>go('inspections',{form:true,variantId:r.variantId,locationId:r.locationId,batchId:r.batchId}),'secondary small'):null,
        writer()&&r.state==='OPEN'?button('Reconhecer',async()=>{try{await api.request('/alerts/'+r.id+'/acknowledgement',{method:'POST'});toast('Alerta reconhecido. A causa ainda precisa ser tratada.');void scan();go('alerts');}catch(e){toast(failure(e),'error');}},'secondary small'):null)]:[])];
  }));
}
async function alerts(host,p,token){
  const state=select([['OPEN','Abertos'],['ACKNOWLEDGED','Reconhecidos'],['RESOLVED','Resolvidos'],['','Abertos e reconhecidos']],{value:p.state??'OPEN'}),
    sev=select([['','Todas'],...Object.entries(severity)],{value:p.severity||''});
  const data=await list('/alerts',{page:p.page||0,state:state.value,severity:sev.value}),lookup=await names(data.items);
  const filters=el('form',{class:'filters'},field('Situação',state),field('Prioridade',sev),submitButton('Filtrar'));
  formBusy(filters,async()=>go('alerts',{state:state.value,severity:sev.value}),e=>toast(failure(e),'error'));
  replace(host,notice('Reconhecer um alerta registra ciência da equipe. Não resolve o vencimento nem altera estoque.'),
    panel('Central de alertas','Os alertas são atualizados a cada minuto enquanto esta página estiver aberta.',button('Atualizar',()=>{void scan();go('alerts',p);}),
      filters,data.items.length?alertTable(data.items,lookup,token):empty('Nenhum alerta para estes filtros.'),pager(data,page=>go('alerts',{...p,page}))));
}
async function reports(host){
  const [locations,categories]=await Promise.all([cachedLocations(),allPages('/categories')]);
  const today=civilToday(company.timeZone),end=new Date(today+'T00:00:00Z');end.setUTCDate(end.getUTCDate()+30);
  const kind=select([['expirations','Produtos por validade'],['inventory','Saldo de estoque'],['movements','Movimentos'],['losses','Perdas e descartes'],['inspections','Conferências']]),
    format=select([['pdf','PDF'],['csv','CSV']]),from=input({type:'date',value:today,required:true}),to=input({type:'date',value:end.toISOString().slice(0,10),required:true}),
    location=select([['','Todos'],...locations.map(l=>[l.id,l.name])]),category=select([['','Todas'],...categories.map(c=>[c.id,c.name])]);
  const fromField=field('Data inicial',from),toField=field('Data final',to);
  kind.addEventListener('change',()=>{
    const inventory=kind.value==='inventory';fromField.hidden=toField.hidden=inventory;from.required=to.required=!inventory;
    from.value=kind.value==='expirations'?today:today.slice(0,7)+'-01';to.value=kind.value==='expirations'?end.toISOString().slice(0,10):today;
  });
  const form=el('form',{class:'form-grid'},field('Tipo de relatório',kind),field('Formato',format),fromField,toField,field('Local',location),field('Categoria',category),
    el('div',{class:'form-actions'},submitButton('Baixar relatório')));
  bindForm(form,async()=>{
    const dated=kind.value!=='inventory';if(dated&&from.value>to.value)throw new ApiError(400,'Data inicial deve ser anterior ou igual à final.');
    const blob=await api.request(query('/reports/'+kind.value,{format:format.value,locationId:location.value,categoryId:category.value,...(dated?{from:from.value,to:to.value}:{})}),{as:'blob'});
    const url=URL.createObjectURL(blob),link=el('a',{href:url,download:'stockflow-'+kind.value+'.'+format.value});
    document.body.append(link);link.click();link.remove();setTimeout(()=>URL.revokeObjectURL(url),1000);toast('Relatório gerado.');
  });
  replace(host,panel('Exportar relatórios','Dados da sua empresa, com os filtros selecionados.',null,form),
    notice('O relatório de validades em PDF inclui as fotos disponíveis. O CSV facilita a análise em planilhas. Intervalos seguem o fuso da empresa.'));
}
// Restauração de sessão a partir do cookie HttpOnly. Nenhum token em storage do JS.
(async()=>{
  if(pendingLogout()){auth('Há um encerramento de sessão pendente.','warning');$('logout-retry').hidden=false;return;}
  try{await api.refresh();await start();}
  catch(e){if(e.status===401)auth();else auth(failure(e),'warning');}
})();
