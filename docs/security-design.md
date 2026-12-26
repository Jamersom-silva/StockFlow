# StockFlow — Arquitetura de segurança e modelagem de ameaças

Status: identidade, catálogo, estoque, validades, relatórios e integrações implementados (etapas 05–10). Não há certificação ou garantia de segurança; revisão antes da v1.0.

## 1. Limites de confiança

```mermaid
flowchart LR
  C[Usuario ou PDV nao confiavel] -->|TLS| P[Proxy do instalador]
  P --> S[Spring Security]
  S --> T[Contexto autenticado de empresa e scopes]
  T --> U[Casos de uso e autorizacao de objeto]
  U --> D[(PostgreSQL privado)]
  U --> I[(Volume privado de imagens)]
  U --> L[Auditoria sanitizada]
  J[Scheduler interno] --> U
```

Os clientes não são confiáveis; tenant, papel, estado e identidade não podem ser impostos pelo corpo HTTP. Proxy e host são operados pelo instalador. Nenhuma credencial default de produção e nenhum acesso do autor à instalação. Publicar somente proxy/API conforme configuração; PostgreSQL sem porta pública por padrão.

## 2. Identidade e autenticação

### Pessoas
- Bootstrap por procedimento local único, com segredo fornecido pelo operador e usuário OWNER inicial; sem cadastro público de empresas por padrão. Depois, OWNER gera convite de membro para a própria empresa com segredo aleatório, digest, expiração proposta de 24 horas e uso único. O operador entrega convite por canal seguro. Na aceitação, conta nova estabelece senha; conta existente comprova a senha vigente, sem redefinição pelo OWNER do tenant. Instalação multiempresa exige provisionamento explícito pelo operador; não conceder acesso cruzado ao OWNER.
- Senhas com encoder adaptativo do Spring Security (Argon2id: salt 16 bytes, hash 32 bytes, memória 19 MiB, 2 iterações, paralelismo 1); senhas e tokens nunca aparecem em logs/URLs. Limitar tentativas de autenticação (60/IP e 10/conta por janela de cinco minutos, em memória e por instância), com resposta genérica; não confiar em X-Forwarded-For arbitrário.
- Login por e-mail e senha mais companyId explícito; verificar associação ativa em empresa ativa. Usuário com múltiplas empresas escolhe empresa autorizada e recebe novo token para ela; sem token global para operar estoques.
- JWT de acesso proposto: 15 minutos, assinatura assimétrica RS256 com par de chaves provisionado por instalação, claims sub, tenant, iss, aud, iat, exp, jti, mv (versão da associação); validar assinatura, algoritmo permitido, emissor, audiência e tempo; verificar associação, status e papel vigentes em toda requisição (role no token não é autoridade única).
- Token de renovação opaco aleatório de alta entropia, prazo absoluto de 7 dias por família, digest no banco, rotacionado em transação; reuso revoga família; logout revoga sessão de renovação. JWT já emitido expira em até 15 min após logout normal; para revogação imediata em desligamento, associação inativa e versão de autenticação são verificadas a cada pedido, inclusive após reativação. Sem segredo no repositório. A chave RSA da instalação persiste em arquivo privado. Rotação com convivência de chaves antigas é pendência antes da v1.0; a substituição atualmente invalida JWTs anteriores.
- Interface de referência usa access token em memória; refresh via cookie HttpOnly/Secure/SameSite com proteção CSRF específica quando usado em navegador. Contrato de integração de login/refresh em JSON destinado a clientes que armazenam tokens de forma segura; preferir BFF ou fluxo de cookie para navegador, detalhar na fase da interface. Não usar localStorage para refresh. HTTPS obrigatório fora de desenvolvimento local; CORS restritivo e sem credenciais com origens coringa.

### Sistemas externos
- API key opcional, emitida por OWNER com nome, escopos e expiração; segredo aleatório criptograficamente seguro com pelo menos 256 bits, formato prefixo público + segredo, exibido uma vez.
- Persistir apenas digest (HMAC-SHA-256 com material derivado da chave RSA privada persistente, por domínio separado, para chaves de alta entropia), comparação constante, revogação/expiração consultadas a cada pedido. Rotação lógica mantém identidade de integração para deduplicação. Guardar versões de credenciais e invalidar versão revogada, sem remover histórico. JWT e API key simultâneos são rejeitados; chave não permite autenticar como usuário.
- Chaves com escopo mínimo por operação, não administram usuários/empresas, não podem emitir outras chaves. Rate limits por chave e tenant, com 429 e Retry-After. Limitação inicial em processo (instância única); rever se implantação horizontal.

## 3. Matriz RBAC inicial

| Operação | OWNER | MANAGER | OPERATOR | VIEWER |
|---|:---:|:---:|:---:|:---:|
| Usuários, papéis, configurações empresa, API keys | Sim | Não | Não | Não |
| Ler catálogo, saldos, conferências e alertas | Sim | Sim | Sim | Sim |
| Criar/editar produto, categoria, fornecedores, locais, fotos | Sim | Sim | Não | Não |
| Registrar conferência física e lote manual | Sim | Sim | Sim | Não |
| Entradas, saídas e transferências ordinárias | Sim | Sim | Sim | Não |
| Ajustes, descartes, reversões e conciliação | Sim | Sim | Não | Não |
| Reconhecer alertas | Sim | Sim | Sim | Não |
| Gerar relatórios | Sim | Sim | Não | Sim |
| Consultar auditoria | Sim | Sim | Não | Não |

Escopos de integração distintos do RBAC: catalog:read (produtos, categorias e fotos), stock:read (locais, saldos e movimentos), stock:write (IN/OUT diretos, distintos dos eventos de venda), batch:read, alerts:read (sem operações de administração, descarte, ajuste ou reversão manual), sales:write (venda/cancelamento/devolução associados às próprias referências). Acesso em objeto continua obrigatório mesmo se usuário tiver papel/escopo correto. JWT necessário para ações administrativas.

## 4. Isolamento e prevenção de vazamento

- Consultas sempre por tenant_id + identificador; FKs compostas para impedir referências cruzadas; relações, contagens, filtros, arquivos, PDF, auditoria e scheduler seguem o mesmo isolamento.
- Propagar contexto explicitamente para tarefas internas; scheduler enumera empresas ativas com identidade de sistema e processa uma empresa por transação. Não depender de ThreadLocal sem limpeza em pools/async.
- Avaliar RLS como camada adicional antes do release: papel de execução não proprietário e sem BYPASSRLS; contexto transacional (SET LOCAL) testado com pool, sem variável herdada entre transações. Até validação, não anunciar proteção RLS.
- DTOs com allowlist de campos e validação; não aceitar entidades JPA como entrada. Respostas não expõem password_hash, digest, object_key interno ou credenciais; IDs de objeto de outro tenant retornam 404 para não revelar existência.
- Upload PNG/JPEG: 5 MiB e no máximo 16 megapixels de entrada; verificar formato real e dimensões antes de decodificar, subamostrar a até 2048 px no maior lado, reencodar pixels e remover metadados originais. Uma operação de upload concorrente por instância; rejeitar SVG, executáveis, caminhos fornecidos pelo usuário e conteúdo inválido. Caminho gerado pelo servidor, fora de diretório público; autorização em todo download. Escrita temporária + publicação atômica no volume; remoção do arquivo anterior após commit e remoção da nova foto em rollback conhecido. Crash/commit desconhecido pode deixar órfãos; reconciliação, quota e recuperação coordenada devem ser testadas antes da v1.0.
- PDF gerado apenas de dados consultados e imagens locais autorizadas; não buscar URLs arbitrárias. Limites implementados: 1.000 linhas, até 100 fotos distintas no PDF de validades, 24 MiB, 366 dias inclusivos, orçamento cooperativo de 30 s e consulta de 15 s, uma exportação por instância e quota por tenant/usuário (20/5 min). Captura sob trava compartilhada, renderização fora da transação, sem cache público nem URLs externas. Acima do limite orientar filtros menores (posteriormente job assíncrono). CSV neutraliza fórmulas de planilha em células livres.
- Swagger disponível em desenvolvimento; produção desabilitado ou protegido por configuração. Actuator expõe somente health mínimo autorizado à rede de monitoramento, sem detalhes sensíveis. Produção sem stack trace em erro, sem logs de corpo/token, requestId para correlação.

Controle V4: escritas de estoque, identidade e catálogo serializadas por linha da empresa; FKs compostas, posição única inclusive lote NULL, CHECK de saldo não negativo e ledger/idempotência append-only. Idempotência manual é por tenant/usuário/operação; replay idêntico não altera saldo. V5 estende a deduplicação às conferências imutáveis e persiste alertas com índice ativo único por tenant/tipo/variante/local/lote. Escritas de conferência e reconhecimento revalidam associação e papel sob o mesmo lock; scheduler usa transação por tenant. V6 aplica a mesma trava a emissões, rotações, revogações e eventos de integração; ledger discrimina USER e INTEGRATION com FKs condicionais e aliases de retry duráveis. Análise de contenção/throughput permanece planejada.

## 5. Registro de ameaças e testes

| Ameaça | Controle proposto | Teste obrigatório |
|---|---|---|
| Acesso por ID de outra empresa (BOLA) | Autorização de objeto e FK tenant | A tenta ler/alterar foto, lote, alerta e PDF de B; 404 e sem vazamento em listas |
| JWT inválido ou vencido | Decodificador, assinatura, claims, associação ativa | Expirado, assinatura/aud/iss incorretos, tenant inativo → 401/403 |
| Escalada de papel/atributo | RBAC e allowlist de DTO | OPERATOR não cria chave nem ajusta saldo, tentativa de impor tenant/role falha |
| Exposição de segredo | Digest, logs sanitizados, segredo externo | Sem chave/senha/token no banco em claro, relatório ou log |
| Repetição de venda e concorrência | Idempotência, transações e constraints | 2 vendas simultâneas + replay; saldo e histórico consistentes |
| Upload hostil e leitura arbitrária | Validação, reencode, tamanho e autorização | Caminho malicioso, imagem corrompida, arquivo grande, download de outro tenant |
| Consumo de recursos | Paginação, rate limit, limites de PDF e requests | 429/413/422 adequados; outro tenant continua atendido |
| Alteração de trilha | Audit append-only, papel DB mínimo | Update/delete rejeitado pelo papel operacional; segredos nunca auditados |
| Falha após backup ou restart | Backup coordenado DB/imagens/segredos e restauração testada | Restaurar em instalação de teste e validar fotos, login, alertas e saldos |
| Dependência vulnerável/configuração insegura | Análise de dependências, atualização, secrets scanning, container não root | CI verifica dependências conforme política e smoke test do pacote Docker |

## 6. Operação e aceitação

Operador controla TLS, usuários, chaves, credenciais do banco, volume, backups, monitoramento e atualizações. Documentar backup consistente com janela sem gravações no MVP, retenção configurável e restauração ensaiada; restringir acesso e criptografar backup conforme ambiente. Segredos críticos devem ser recuperáveis por procedimento seguro, sem divulgação.

Os controles serão rastreados nos testes unitários, integração PostgreSQL real e casos end-to-end. Revisão final de ameaças e vulnerabilidades antes da v1.0. Parâmetros numéricos são defaults propostos, a validar em implementação e benchmark; nenhuma auditoria de segurança foi executada.

Referências: [OWASP API Security Top 10](https://owasp.org/API-Security/editions/2023/en/0x11-t10/), [OWASP File Upload](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html), [Spring Security JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html), [RFC 8725](https://www.rfc-editor.org/rfc/rfc8725).

V6: os escopos efetivos e a identidade lógica da credencial são revalidados sob a trava de tenant; chave de API não autentica usuário. Quotas iniciais em memória e expiração de até 366 dias; veja [integrações](integrations.md). Troca da chave RSA da instalação invalida chaves de integração e exige rotação pelo OWNER. Não reivindicamos auditoria externa ou certificação.


## Adaptador de sessão da interface (fase 10)
O frontend same-origin usa JWT apenas em memória e refresh rotativo em cookie HttpOnly/Secure/SameSite=Strict com Path=/ui/session. Os endpoints REST continuam sem autenticação por cookie. A sessão exige cabeçalho não simples, origem compatível, limites de autenticação existentes e ausência de credenciais ambíguas. CSP, no-store, HTTPS no proxy e DOM sem HTML dinâmico são requisitos. Ver [guia da UI](ui.md).


## Fechamento da v1
Revisão adicional: resolução de caminhos decodificados para as guardas HTTP, hash de senha com dois slots concorrentes, limites de conexões, logs de status e duração sem credenciais, Compose sem capabilities adicionais e backup/restore coordenado. A política de backup e os limites operacionais estão em [operations.md](operations.md). Não se trata de pentest externo ou certificação.
