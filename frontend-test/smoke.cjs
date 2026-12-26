// Smoke de navegador contra o Spring Boot + PostgreSQL reais do pipeline (sem mocks).
const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const fs=require('node:fs/promises');
(async()=>{
  const base=process.env.STOCKFLOW_UI_TEST_URL||'http://localhost:18080';
  const browser=await chromium.launch({headless:true,...(process.env.CHROMIUM_EXECUTABLE?{executablePath:process.env.CHROMIUM_EXECUTABLE,args:['--no-sandbox','--disable-dev-shm-usage']}: {})});
  const context=await browser.newContext({viewport:{width:1280,height:850},acceptDownloads:true});
  const page=await context.newPage(),errors=[];
  page.on('pageerror',e=>errors.push(e.message));
  page.on('dialog',dialog=>dialog.accept());
  const waitText=async text=>page.getByText(text,{exact:true}).filter({visible:true}).first().waitFor({timeout:15000});
  const nav=name=>page.getByRole('navigation',{name:'Seções do sistema'}).getByRole('button',{name,exact:false}).click();
  try {
    await page.goto(base);
    await page.locator('#company-id').fill(process.env.STOCKFLOW_BOOTSTRAP_COMPANY_ID);
    await page.locator('#email').fill(process.env.STOCKFLOW_BOOTSTRAP_OWNER_EMAIL);
    await page.locator('#password').fill(process.env.STOCKFLOW_BOOTSTRAP_OWNER_PASSWORD);
    await page.getByRole('button',{name:'Entrar',exact:true}).click();
    await waitText('Sua operação em dia');
    // Refresh HttpOnly persiste sem segredos em localStorage/sessionStorage.
    const cookie=(await context.cookies()).find(c=>c.name==='stockflow_ui_refresh');
    assert.ok(cookie?.httpOnly&&cookie.secure&&cookie.sameSite==='Strict');
    assert.equal(cookie.path,'/ui/session');
    await page.reload();await waitText('Sua operação em dia');
    assert.equal(await page.evaluate(()=>Object.keys(localStorage).length),0);
    await page.getByRole('button',{name:'Ativar som'}).click();
    await page.getByRole('button',{name:'Desativar som'}).waitFor();
    // Cadastro com câmera/arquivo, conferência independente de saldo e alerta vencido.
    await nav('Produtos');await page.getByRole('button',{name:'Cadastrar produto'}).click();
    const suffix=Date.now().toString(36),product='Bebida UI '+suffix,sku='UI-VAL-'+suffix,lot='UI-LOTE-'+suffix;
    await page.getByLabel('Nome do produto').fill(product);
    await page.getByLabel('SKU',{exact:true}).fill(sku);
    await page.getByLabel('Controlar saldo de estoque').uncheck();
    const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aLrcAAAAASUVORK5CYII=','base64');
    await page.getByLabel('Foto do produto').setInputFiles({name:'produto.png',mimeType:'image/png',buffer:png});
    await page.getByRole('button',{name:'Salvar produto'}).click();
    await page.getByRole('heading',{name:product,exact:true}).waitFor();
    await page.getByRole('img',{name:'Foto de '+product}).waitFor();
    await page.getByRole('button',{name:'Conferir produto'}).click();
    await page.getByRole('button',{name:'Novo lote'}).click();
    await page.getByLabel('Código do lote').fill(lot);
    const yesterday=new Date(Date.now()-172800000).toISOString().slice(0,10);
    await page.getByLabel('Data de validade').fill(yesterday);
    await page.getByRole('button',{name:'Cadastrar lote'}).click();
    await waitText('Lote cadastrado.');
    await page.getByLabel('Quantidade observada').fill('4');
    await page.getByRole('button',{name:'Salvar conferência'}).click();
    await page.getByRole('heading',{name:'Histórico de conferências'}).waitFor();
    await waitText(lot);
    await nav('Alertas');await waitText(product);
    await waitText('Vencido');await page.getByRole('row').filter({hasText:product}).getByRole('button',{name:'Reconhecer'}).click();
    await waitText('Alerta reconhecido. A causa ainda precisa ser tratada.');
    await page.getByLabel('Situação').selectOption('ACKNOWLEDGED');
    await page.getByRole('button',{name:'Filtrar'}).click();await waitText(product);await waitText('Reconhecido');
    // Produto sem validade atende também comércio de tecidos, bebidas, etc.
    await nav('Produtos');await page.getByRole('button',{name:'Cadastrar produto'}).click();
    const second='Tecido UI '+suffix;
    await page.getByLabel('Nome do produto').fill(second);await page.getByLabel('SKU',{exact:true}).fill('UI-EST-'+suffix);
    await page.getByLabel('Unidade de medida').fill('m');await page.getByLabel('Rastreabilidade').selectOption('NONE');
    await page.getByLabel('Permitir quantidade fracionada').check();
    await page.getByRole('button',{name:'Salvar produto'}).click();
    await page.getByRole('heading',{name:second,exact:true}).waitFor();
    await page.getByRole('button',{name:'Movimentar estoque'}).click();
    await page.getByLabel('Quantidade',{exact:true}).fill('2,5');
    await page.getByLabel('Motivo',{exact:true}).fill('Entrada pelo navegador');
    await page.getByRole('button',{name:'Registrar movimento',exact:true}).last().click();
    await page.getByRole('heading',{name:'Saldo atual'}).waitFor();await waitText(second);await waitText('2.5 m');
        // Exportação real e layout móvel sem overflow horizontal.
    await nav('Relatórios');await page.getByLabel('Data inicial').fill(yesterday);await page.getByLabel('Data final').fill(yesterday);
    const [download]=await Promise.all([page.waitForEvent('download'),page.getByRole('button',{name:'Baixar relatório'}).click()]);
    const bytes=await fs.readFile(await download.path());assert.equal(bytes.subarray(0,5).toString(),'%PDF-');
    await page.setViewportSize({width:390,height:844});
    await nav('Visão geral');await waitText('Sua operação em dia');
    assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1),'overflow horizontal na tela móvel');
    if(process.env.STOCKFLOW_UI_SCREENSHOT)await page.screenshot({path:process.env.STOCKFLOW_UI_SCREENSHOT,fullPage:true});
    await page.locator('#mobile-logout').click();await waitText('Sessão encerrada.');
    assert.equal((await context.cookies()).some(c=>c.name==='stockflow_ui_refresh'),false);
    assert.deepEqual(errors,[]);console.log('Browser smoke OK: sessão, cadastro, foto, conferência, alerta, movimento, PDF, mobile e logout.');
  }catch(e){console.error((await page.locator('#main').innerText()).slice(0,1800));throw e;}finally {await browser.close();}
})().catch(error=>{console.error(error.message);process.exitCode=1;});
