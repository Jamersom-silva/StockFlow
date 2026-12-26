# StockFlow — Contratos REST v0.5

Status: 53 operações de identidade, catálogo, estoque, validades e relatórios implementadas; restante planejado. [OpenAPI 3.1](openapi.json) é o contrato de referência completo. Reavaliar esquemas por módulo, executar lint da especificação e testes de conformidade antes do release.

## 1. Convenções

- Prefixo /api/v1, JSON UTF-8. API pública = contrato aberto e consumível em instalação própria; endpoints de negócio não são anônimos.
- JWT: Authorization: Bearer <token>. Integração: X-API-Key: <secret>. Nunca enviar ambos na mesma requisição. Tenant vem da autenticação e membership, não de cabeçalho/body arbitrário. Apenas login recebe companyId como seleção autorizada.
- UUID nos IDs, datas ISO 8601 (YYYY-MM-DD), instantes UTC RFC 3339. Quantidades decimais exatas como strings (ex.: "2.500") para não perder precisão em clientes JSON. Respostas com quantities como string; rejeitar fração em unidade indivisível.
- Listas: page (base 0), size (padrão 20, máximo 100), ordenação estável por chave com id como desempate. Resposta: items, page, size, totalElements. Busca de produtos por q (texto literal de nome, descrição, SKU ou barcode), sku (exato, case-insensitive), barcode (exato) retorna candidatos; código de barras não identifica lote. Listas incluem arquivados com active; variantes por produto limitadas a 50 inicialmente.
- 201 com Location para criação síncrona, 200 para leitura/ação com resultado, 204 sem corpo para exclusão lógica/revogação. 400 JSON inválido, 401 credencial ausente/inválida, 403 credencial sem permissão, 404 inexistente ou fora do tenant, 409 conflito de estado, 413 upload grande, 415 mídia não aceita, 422 regra/validação, 429 quota, 500 erro genérico. Formato application/problem+json conforme RFC 9457 com code, requestId, errors opcionais. Não revelar stack trace ou dados de outro tenant.
- DTOs recusam campos não declarados, em especial tenantId, actorId, quantidade contábil e papel onde não seja campo autorizado. Rotas de estado histórico não aceitam DELETE/PUT de movimentos.
- POST /movements, /movements/{id}/reversals, /inspections e /integrations/sales exigem Idempotency-Key (UUID gerado pelo cliente e retido em retry) e deduplicação escopada por tenant/principal/operação. Vendas têm também externalEventId estável da integração; chaves de retry não substituem eventos. Em retry idêntico devolver o status e resultado original; payload diferente com mesma chave = 409. Para ações manuais usar idempotency_records com principal do tipo USER e chave genérica; guardar junto à transação. V4/V5 preservam idempotência manual sem expiração automática; política de retenção antes da v1.0. Eventos externos duráveis enquanto movimento existir; limitar tamanho de chave.

## 2. Catálogo de operações planejadas

Todas as rotas de negócio assumem /api/v1.

| Operação | Finalidade | Acesso |
|---|---|---|
| POST /auth/login | Selecionar empresa autorizada, autenticar, emitir tokens | Público com rate limit |
| POST /auth/refresh | Rotacionar refresh token | Refresh válido |
| POST /auth/invitations/accept | Aceitar convite de uso único, criar conta ou comprovar senha de conta existente | Convite válido |
| POST /auth/logout | Revogar sessão | Refresh válido |
| GET /me | Usuário, tenant ativo e papel | JWT |
| GET/PATCH /company | Ler/configurar empresa ativa | JWT; PATCH OWNER |
| GET/POST /memberships | Listar membros e emitir convite de uso único | OWNER |
| PATCH /memberships/{userId} | Papel e status | OWNER |
| GET/POST /categories, /suppliers, /locations | Catálogo de apoio | Leitura autorizada; escrita gestor |
| PATCH /categories/{id}, /suppliers/{id}, /locations/{id} | Alteração e arquivamento | Gestor |
| GET/POST /products | Pesquisar e cadastrar produto com variante inicial | Leitura autorizada; escrita gestor |
| GET/PATCH /products/{id} | Detalhe/edição/arquivamento | Leitura autorizada; escrita gestor |
| GET/POST /products/{id}/variants | Listar/criar variante | Leitura autorizada; escrita gestor |
| PATCH /variants/{id} | Alterar variante | Gestor |
| PUT/GET/DELETE /products/{id}/image | Enviar, baixar ou remover foto | Escrita gestor; leitura autorizada |
| GET/PUT /products/{id}/expiration-policy | Política de vencimento | Leitura autorizada; escrita gestor |
| GET/PUT /variants/{id}/minimum-stock/{locationId} | Limite de estoque local | Leitura autorizada; escrita gestor |
| GET/POST /batches | Buscar/cadastrar lote | Leitura autorizada; operador ou gestor |
| GET /inventory | Consultar saldo por local/variante/lote | Leitura autorizada |
| GET/POST /movements | Histórico ou movimento atômico | Escrita conforme tipo e RBAC |
| POST /movements/{id}/reversals | Compensar original | Gestor |
| GET/POST /inspections | Conferência registrada e nova observação | Leitura autorizada; operador ou gestor |
| GET /alerts | Consultar alertas e severidade | Leitura autorizada |
| POST /alerts/{id}/acknowledgement | Reconhecer sem encerrar | Operador ou gestor |
| GET /reports/expirations | PDF ou CSV filtrado por datas e local | Gestor ou VIEWER |
| GET /reports/inventory, /reports/movements, /reports/losses, /reports/inspections | Relatórios de apoio | Gestor ou VIEWER |
| GET/POST /api-keys | Consultar metadados / emitir segredo | OWNER |
| GET/DELETE /api-keys/{id} | Consultar / revogar integração | OWNER |
| POST /api-keys/{id}/rotation | Rotacionar credencial, preservando identidade | OWNER |
| POST /integrations/sales | Evento de venda confirmado, cancelamento ou devolução | API key sales:write |
| GET /integrations/sales | Reconciliação por externalEventId | API key sales:write própria ou OWNER com integrationId |
| GET /audit-events | Auditoria paginada | OWNER ou MANAGER |

Gestor = OWNER ou MANAGER. API keys apenas onde escopos explícitos do documento de segurança forem permitidos; não acessam toda rota de leitura indiscriminadamente. O OpenAPI especifica 60 operações implementadas após V6, incluindo rotação e consulta de evento externo para reconciliação. Consulte [integrações](integrations.md) para escopos, limites, geração e armazenamento da chave.

PATCH de catálogo distingue campo ausente (preserva) de null explícito em categoryId, description, barcode e contact (remove). Outros campos não aceitam null. POST/PATCH JSON do catálogo limitado a 64 KiB; foto multipart limitada a 5 MiB e 16 megapixels. Consulte [catálogo](catalog.md).

POST /movements e /movements/{id}/reversals exigem Idempotency-Key UUID; resposta idêntica 201 e Location da movimentação original em retry. Transferência e reversão são compensações atômicas. Quantidades são strings decimais estritas; saldo não negativo. Leia [estoque](inventory.md) para FEFO, proteção de lote vencido, regras de reversão e limites. V5 adiciona alertas reavaliados na mesma transação.

## 3. Sequências principais

```mermaid
sequenceDiagram
  participant P as PDV
  participant A as API
  participant D as PostgreSQL
  P->>A: Evento confirmado + credencial + Idempotency-Key
  A->>D: Validar/criar registro de deduplicacao e travar estoque
  alt Evento novo e saldo disponivel
    A->>D: Persistir movimento, saldo e auditoria (commit)
    A-->>P: 201 + identificador
  else Evento repetido identico
    A-->>P: Resultado original
  else Conflito ou saldo insuficiente
    A-->>P: 409 + Problem Details
  end
```

PDV comunica após venda confirmada, não durante leitura preliminar. Se StockFlow estiver indisponível, o PDV mantém evento em fila própria e reenvia; não afirmar que a venda fiscal foi bloqueada no caixa. API não lê banco nem intercepta comunicação de terceiros sem integração autorizada. Se lote não vem, FEFO é inferência. Para estorno, usar externalEventId novo e originalExternalEventId referenciando venda original; quantidades cumulativas limitadas e lote reavaliado.

### Conferência manual

POST /inspections recebe variantId, locationId, batchId (obrigatório quando lote controlado) e observedQuantity (string decimal não negativa), com notes opcional. Identidades e horário do registro vêm do servidor. Cadastrar produto e lote antes de conferir; interface pode orquestrar esse fluxo e exibir foto. Cadastrar lote inexistente pelos endpoints próprios (não exigir lote conhecido antecipadamente pelo funcionário). Retorna observação e modo de quantidade. Em estoque gerenciado, eventual ajuste é ação distinta do gestor.

GET /alerts?state=OPEN&locationId=... lista alertas. Estado omitido retorna OPEN e ACKNOWLEDGED, exclui RESOLVED. Alertas incluem severity, expiresOn quando aplicável, observedQuantity, recordedQuantity (null quando não gerenciado), lastInspectedAt, stale, updatedAt. O futuro cliente alerta ao primeiro recebimento ou escalonamento usando id+severity+episode; polling proposto de 60 segundos quando aberto. Se offline, avisar conexão ausente; consultar ao retornar. SSE/Push são melhorias opcionais.

Consulta/alteração de política por produto EXPIRY, conferências imutáveis, idempotência e reconhecimento estão disponíveis com JWT. O mínimo usa saldo registrado agregado por local. Veja [validades](expiration.md) para limites inclusivos, episódios, política de stale e scheduler. API key alerts:read permite somente consulta de alertas, não conferências, políticas ou reconhecimento.

### PDF de validade

GET /reports/expirations?from=2027-01-01&to=2027-01-31&format=pdf
Filtrar validade no intervalo inclusivo em data civil local (não data de cadastro), local e categoria opcionais. Relatório corrente, não reconstrução histórica de estoque. Resposta application/pdf via attachment com nome gerado; cabeçalho da empresa, intervalo e data de emissão, foto opcional, SKU/nome, local, lote, validade, saldo registrado, quantidade observada, última conferência, severidade e marca de desatualizado. Indicar se relatório usa saldo ou observação; exibir ambos quando presentes. CSV disponível sem imagens. As cinco rotas de relatórios usam JWT (OWNER/MANAGER/VIEWER), 1000 linhas, 100 fotos distintas no PDF de validade, 24 MiB, intervalo máximo de 366 dias, quota e timeout. Estoque é corrente e não aceita datas; movimentos, perdas e conferências filtram instante do registro por intervalo civil inclusivo. Perda é somente descarte e suas reversões. Veja [relatórios](reports.md). Nenhum link público de download.

## 4. Critérios de aceitação

- Requisições têm entradas/respostas e erros previsíveis; Swagger descreve autenticação, escopos e limites.
- Produtos sem validade não exigem lote; loja de tecidos aceita quantidade decimal.
- Consulta/relatório não inclui outras empresas; URL de foto não fornece acesso anônimo.
- Repetição de venda e conferência não duplica registro; movimentos não deixam saldo negativo.
- Alertas persistem após reconhecimento e após reinício da aplicação.
- Contrato versionado e testado no CI durante implementação; mudanças incompatíveis exigem nova versão da API.

Referência: [RFC 9457 — Problem Details](https://www.rfc-editor.org/rfc/rfc9457).
