# Interface de referência (opcional)

A REST API continua sendo o produto principal. A interface em português é servida pelo próprio Spring Boot, em `/ui/` (ou `/`), sem CDN, serviço de autenticação externo ou build Node em produção. Cada instalação mantém seus próprios dados e credenciais.

## Acesso

1. Suba o Docker Compose conforme o README.
2. Provisione a empresa e seu OWNER pelo [CLI de bootstrap](identity.md).
3. Abra `http://localhost:8080/ui/` (ou a porta configurada). Entre com UUID da empresa, e-mail e senha. A tela também aceita convites já emitidos pelo administrador.
4. Em produção, use HTTPS no proxy reverso, passe a origem pública exata em `STOCKFLOW_UI_ORIGIN=https://estoque.exemplo.com` e mantenha `STOCKFLOW_UI_SECURE_COOKIE=true`.
5. Se só precisar da REST API, defina `STOCKFLOW_UI_ENABLED=false`. Os recursos e endpoints de sessão da interface deixam de ser públicos. Os endpoints `/api/v1`, Swagger opt-in, JWT e API Keys não mudam.

HTTP com Secure funciona em localhost nos navegadores compatíveis, não em endereços LAN em HTTP. Para acesso de celulares reais use HTTPS. `STOCKFLOW_UI_SECURE_COOKIE=false` é exceção exclusiva de desenvolvimento em rede isolada.

## Fluxos

| Área | Operação |
| --- | --- |
| Visão geral | Indicadores reais e atalhos para alertas e rotinas. |
| Produtos | Busca paginada, cadastro com variante inicial, unidade, lote/validade, edição de nome/descrição e foto JPG/PNG de até 5 MiB. |
| Estoque | Saldo e histórico; entradas, saídas, ajustes, transferências e descartes conforme papel. Saída FEFO opcional para produtos com validade. |
| Conferências | Busca por SKU/nome/código de barras, cadastro/seleção de lote e quantidade física (inclusive zero), sem alterar saldo. |
| Alertas | Lista paginada, filtros, reconhecimento e atalho para nova conferência. Atualização aproximada a cada 60 segundos. |
| Relatórios | PDF e CSV reais, filtros por período/local/categoria e download privado. |

OWNER/MANAGER gerenciam produtos e fotos; OPERATOR realiza rotinas permitidas de estoque/conferência/alertas; VIEWER consulta sem alterar. O botão não é uma fronteira de segurança: o backend sempre aplica RBAC e tenant. A interface de referência ainda não cobre administração de membros, fornecedores, categorias/locais, políticas, chaves API, variantes adicionais ou reversões; use os endpoints documentados para essas operações.

## Som e uso móvel

- Clique em **Ativar som** para autorizar o áudio no navegador. O teste emite dois beeps locais; depois, apenas novos episódios OPEN ou agravamento geram aviso (um por rodada).
- Os alertas são persistidos no servidor; a interface consulta até 1.000 abertos por ciclo e indica quando o volume ultrapassa esse limite. Reconhecimento não resolve o problema, e a ausência de som não significa ausência de alerta.
- A aba precisa permanecer aberta; suspensão de aba, economia de energia, navegador fechado ou falta de conexão podem interromper o polling e o áudio. Não há push em segundo plano, SMS ou dependência de serviço externo nesta etapa.
- Em celular, as telas se adaptam ao viewport e o seletor de foto solicita a câmera traseira quando o navegador permite. Os dados ficam sob a infraestrutura instalada.

## Segurança e resiliência

- Adaptador interno `POST /ui/session/login|refresh|logout` reutiliza IdentityService e os limites de autenticação. O refresh token rotativo fica em cookie HttpOnly, Secure, SameSite=Strict, Path=/ui/session; o JWT fica em memória. Nenhum token em localStorage ou sessionStorage.
- O navegador autentica `/api/v1` exclusivamente com Bearer e omite cookies. O adaptador de sessão exige cabeçalho próprio não simples, bloqueia origem externa e credenciais ambíguas; não habilita CORS. CSP estrita, no-store e DOM seguro protegem a superfície da UI; fotos privadas são blobs temporários.
- Refresh é serializado no navegador quando Web Locks está disponível, e BroadcastChannel sinaliza troca/saída a outras abas compatíveis. Não utilize contas de empresas diferentes simultaneamente no mesmo perfil do navegador: o cookie é compartilhado.
- Operações de estoque/conferência usam Idempotency-Key; um erro de rede mantém a chave para repetir o mesmo payload na sessão atual. Ao descartar a tentativa ou recarregar a página, consulte o histórico antes de repetir. Confirmação de movimentação é explícita. O servidor mantém o ledger de idempotência.
- A sessão do navegador não adiciona endpoints ao contrato público de integração; não deve ser usada por PDVs.

## Testes

`node --test frontend-test/ui.test.mjs` valida deduplicação de alertas, retries, renovação da sessão e troca de tenant. O CI usa Playwright contra o Compose e valida login/refresh, produto com foto, lote/conferência, alerta, entrada fracionada de estoque, download PDF, viewport móvel e logout. O teste Java de integração verifica cookie, guardas de origem, ausência de refresh token no JSON, rejeição de cookie na REST API e replay de credencial.
