# StockFlow — API Keys e integração com PDV/ERP

A API é **self-hosted**: cada empresa emite e revoga as próprias chaves na instalação que administra. O StockFlow não lê banco de dados, não intercepta o caixa e não exige infraestrutura do autor. A empresa do PDV precisa configurar a integração, tendo autorização do comércio.

## Identidade e segurança

- Usuários humanos continuam usando `Authorization: Bearer <JWT>`. Apenas OWNER administra chaves por JWT; a integração usa `X-API-Key`. Não combinar as duas credenciais.
- Segredo de 256 bits aleatórios no formato `sfk_<UUID público>.<segredo>`, retornado uma vez em criação/rotação com `Cache-Control: no-store`. Armazenar em cofre de segredos do backend do PDV, nunca em JavaScript público, repositório ou log.
- Somente HMAC-SHA-256 é persistido: a instalação deriva o material HMAC com domínio separado a partir da chave RSA privada persistente. Comparação em tempo constante quando o identificador existe. Preservar `jwt-keys` com o banco no backup. Substituir a chave RSA invalida as API keys vigentes; rotacionar as credenciais das integrações antes de retomar envios, preservando seus IDs.
- Validade obrigatória no futuro (até 366 dias), revogação consultada a cada requisição; rotação desativa imediatamente o segredo anterior sem trocar o ID lógico ou perder deduplicação. Não há período de sobreposição. DELETE revoga a integração inteira definitivamente; criar outra identidade não herda eventos da anterior. Para recuperar um segredo perdido, rotacione, não recrie.
- Limites iniciais por janela fixa de 5 min: 600 requisições por integração, 3.000 tentativas por peer e 60 falhas de autenticação por peer; por instância, sem quota compartilhada ainda. O limite de peer usa endereço remoto observado, não X-Forwarded-For informado pelo cliente. HTTPS fora do localhost é obrigatório; proxy/timeout/quota compartilhada são responsabilidades do instalador.

| Escopo | Rotas |
|---|---|
| catalog:read | GET /categories, /products, /products/{id}, /products/{id}/variants, /variants/{id}, /products/{id}/image |
| stock:read | GET /locations, /inventory, /movements, /movements/{id} |
| stock:write | POST /movements somente IN e OUT, com UUID de idempotência |
| batch:read | GET /batches, /batches/{id} |
| alerts:read | GET /alerts |
| sales:write | POST e GET /integrations/sales |

Não permite gestão de usuários, chaves, relatórios, fornecedores, alterações de catálogo, ajustes, transferências, descartes ou reversões manuais. Não conceda `stock:write` ou escopos de leitura se o PDV não precisar deles; para venda, `sales:write` é suficiente. Não envie a mesma venda também por POST /movements.

## 1. Emitir uma chave

Todos os caminhos abaixo começam em `/api/v1`. OWNER envia POST /api-keys, por exemplo:

```json
{
  "label": "PDV loja principal",
  "scopes": ["sales:write", "catalog:read"],
  "expiresAt": "2027-03-01T00:00:00Z"
}
```

Use data futura válida na emissão. Resposta 201 contém `metadata` (inclui ID lógico) e `secret`. GET /api-keys e GET /api-keys/{id} retornam somente metadados. POST /api-keys/{id}/rotation recebe `{"expiresAt":"2027-04-01T00:00:00Z"}`, retorna 200 com novo segredo. DELETE /api-keys/{id} retorna 204, repetição é inócua. Nunca envie chave real em mensagens de suporte.

## 2. Enviar uma venda confirmada

O PDV envia após a confirmação da venda, com um identificador externo estável e um UUID de retry. O exemplo pressupõe produto previamente cadastrado e saldo disponível:

```bash
# API_KEY e RETRY_ID são variáveis locais; não comite seus valores.
curl -X POST http://localhost:8080/api/v1/integrations/sales \
  -H "X-API-Key: $API_KEY" \
  -H "Idempotency-Key: $RETRY_ID" \
  -H "Content-Type: application/json" \
  -d '{"externalEventId":"PDV-001-123","eventType":"SALE","locationId":"00000000-0000-0000-0000-000000000001","items":[{"sku":"ARROZ-01","quantity":"2"}]}'
```

Substitua o local pelo ID da instalação. Quantidade é string decimal positiva na unidade base. SKU é normalizado sem distinção de caixa; lote pode ser explicitado em `batchId`. 1–100 itens; consolide SKU/lote repetidos e não misture lote informado e omitido para o mesmo SKU. Corpo JSON de até 64 KiB. Produto sem saldo gerenciado, arquivado, lote inválido/vencido, local arquivado ou saldo insuficiente impede toda a operação. Quando EXPIRY não informa lote, FEFO usa lotes elegíveis, mas é uma presunção, não comprovação física. LOT exige lote explícito. Cada item gera uma movimentação; o conjunto de itens é atômico.

Resposta 201: externalEventId, movementIds, acceptedAt. Retry com mesmo UUID ou mesmo externalEventId, payload equivalente (ordem dos itens, caixa do SKU, escala decimal), retorna a resposta original com 201, inclusive após rotação/reinício. UUID alternativo usado num replay também é reservado àquele evento. Conteúdo novo com o mesmo identificador retorna 409. Idempotência de movimentos diretos e eventos confirmados tem namespaces distintos. Limite transacional do evento: 30 s.

## 3. Devolução ou cancelamento

Envie eventType RETURN (parcial ou integral) ou CANCELLATION (todas as quantidades ainda reversíveis), novo externalEventId, novo Idempotency-Key e `originalExternalEventId` da própria venda. Mesmo local, SKU original e, se informado, lote da alocação original. O retorno compensa exclusivamente posições originais; se o lote for omitido, usa ordem das linhas da venda. Se FEFO inferiu o lote, a compensação mantém a marca de presunção. A soma das reversões manuais e externas não pode superar a quantidade vendida; lote vencido não é reposto automaticamente (segregar fisicamente e encaminhar para ajuste/descarte por gestor). Não apaga movimentos nem permite reversão de reversão. A API não processa pagamento, emissão fiscal ou estorno financeiro.

## 4. Reconciliação

PDV deve manter fila durável de eventos confirmados até resposta 201. GET /integrations/sales?externalEventId=PDV-001-123 retorna o resultado aceito; 404 indica que a integração não tem evento aceito com aquela referência. OWNER pode consultar inclusive chave revogada usando JWT e `integrationId` da integração (mesmo tenant). O serviço não persiste tentativas rejeitadas; fila/erros ficam no PDV.

- 401: corrigir credencial (rotacionar se necessário).
- 403: escopo insuficiente, solicitar configuração OWNER.
- 404: SKU, local, lote ou evento não encontrado no tenant/integração.
- 409: conflito de idempotência, saldo ou regra de negócio; investigar, não repetir indefinidamente.
- 422: corrigir validação; se não aceito, pode reenviar após correção.
- 429: aguardar Retry-After; em 5xx, indisponibilidade ou timeout consultar o evento e repetir a mesma requisição.
  
O PDV continua responsável por seu caixa. Uma falha de comunicação **não desfaz a venda fiscal**. O operador pode conferir e reconciliar estoque manualmente, sem simular uma nova venda. Integração real com um fabricante específico, webhooks de saída, conversores de ERP, sincronização de catálogos, processamento assíncrono e quotas distribuídas não foram implementados nesta fase.

## 5. Durabilidade

V6 cria API keys e versões de credencial, eventos externos, relação evento/movimentos, aliases de retry e idempotência de movimento direto. FKs compostas e histórico append-only protegem a atribuição da integração; writes de negócio, revogação e rotação compartilham a trava de empresa. Testcontainer e smoke Compose exercitam o contrato; benchmark, testes de recuperação, observabilidade, política de retenção e revisão de segurança continuam pendentes antes da v1.0.
