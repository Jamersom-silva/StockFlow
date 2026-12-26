// Cria elementos por DOM/textContent. Dados de produtos jamais viram HTML executável.
export function el(tag, attrs = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value == null || value === false) continue;
    if (key === 'class') node.className = value;
    else if (key.startsWith('on') && typeof value === 'function') node.addEventListener(key.slice(2), value);
    else if (key === 'value') node.value = value;
    else if (key === 'checked' || key === 'disabled' || key === 'hidden' || key === 'required' || key === 'selected') node[key] = Boolean(value);
    else node.setAttribute(key, value === true ? '' : String(value));
  }
  function add(value) {
    if (value == null || value === false) return;
    if (Array.isArray(value)) value.forEach(add);
    else node.append(value instanceof Node ? value : document.createTextNode(String(value)));
  }
  children.forEach(add);
  return node;
}
export const $ = id => document.getElementById(id);
export const replace = (node, ...children) => { node.replaceChildren(...children); return node; };
let fieldId = 0;
export function field(label, input, hint = '', extra = '') {
  if (!input.id) input.id = 'field-' + (++fieldId);
  const help = hint ? el('p', { class: 'hint', id: input.id + '-help' }, hint) : null;
  if (help) input.setAttribute('aria-describedby', help.id);
  return el('div', { class: 'field ' + extra }, el('label', { for: input.id }, label), input, help);
}
export function input(attrs={}) { return el('input', attrs); }
export function select(items, attrs={}) {
  const node = el('select', attrs);
  items.forEach(([value, label]) => node.append(el('option', { value }, label)));
  if (attrs.value != null) node.value = attrs.value;
  return node;
}
export function options(node, items, selected='') {
  node.replaceChildren(...items.map(([value,label])=>el('option',{value},label)));
  node.value = selected;
}
export function button(label, onClick, kind='secondary', attrs={}) {
  return el('button', { type:'button', class:'btn '+kind, onclick:onClick, ...attrs }, label);
}
export function panel(title, description='', actions=null, ...content) {
  return el('section',{class:'panel'},el('div',{class:'panel-header'},
    el('div',{},el('h2',{},title),description&&el('p',{},description)),actions),...content);
}
export const empty = text => el('div',{class:'empty'},text);
export const loading = () => el('div',{class:'loading',role:'status'},'Carregando…');
export const notice = (text, kind='') => el('div',{class:'notice '+kind,role:'status'},text);
export const badge = (text, kind='neutral') => el('span',{class:'badge '+kind},text);
export function table(headers, rows) {
  return el('div',{class:'table-wrap',tabindex:'0',role:'region','aria-label':'Tabela de dados com rolagem horizontal'},el('table',{},el('thead',{},el('tr',{},headers.map(h=>el('th',{scope:'col'},h)))),
    el('tbody',{},rows.map(row=>el('tr',{},row.map(cell=>el('td',{},cell)))))));
}
export const cell = (main,sub='') => el('div',{},el('div',{class:'cell-main'},main),sub&&el('div',{class:'cell-sub'},sub));
export function pager(data, go) {
  const page=data.page??0, size=data.size??20,total=data.totalElements??0, pages=Math.max(1,Math.ceil(total/size));
  return el('div',{class:'pagination'},el('span',{},`${total} registro(s) · Página ${page+1} de ${pages}`),
    button('Anterior',()=>go(page-1),'secondary small',{disabled:page===0}),
    button('Próxima',()=>go(page+1),'secondary small',{disabled:page+1>=pages}));
}
export const isoDate = value => value ? String(value).slice(0,10).split('-').reverse().join('/') : '—';
export function localDate(value, zone) {
  if (!value) return '—';
  try { return new Intl.DateTimeFormat('pt-BR',{dateStyle:'short',timeStyle:'short',timeZone:zone}).format(new Date(value)); }
  catch { return '—'; }
}
export function civilToday(zone) {
  const parts=new Intl.DateTimeFormat('en-CA',{timeZone:zone,year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(new Date());
  const pick=type=>parts.find(p=>p.type===type)?.value;
  return `${pick('year')}-${pick('month')}-${pick('day')}`;
}
