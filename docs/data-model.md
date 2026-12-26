# StockFlow — Modelo de domínio e persistência v0.6

Status: modelagem aprovada. V1 (fundação), V2 (identidade, associação, convites, sessões e auditoria), V3 (catálogo e metadados de imagens), V4 (locais, lotes, posições, movimentos, idempotência manual e mínimo de estoque) e V5 (políticas de validade, conferências e alertas) implementadas; relatórios são projeções de leitura e não exigem migration nova. V6 (identidade de integração, credenciais versionadas e eventos externos) implementada. A versão efetiva de associação (`auth_version`) invalida JWTs após desativação/reativação; `rotated_at` permite detectar replay de refresh.

## 1. Conceitos e fronteiras

- Tenant = empresa lógica dentro de uma instalação; uma instalação pode ter várias empresas.
- Produto = identidade comercial (nome obrigatório, categoria, foto opcional). Variante = unidade comercial estocável, com SKU estável, atributos (cor/tamanho etc.) e unidade base. Mesmo um produto simples tem uma variante padrão.
- Local = estoque físico (loja, depósito, seção); cada empresa inicia com um local padrão.
- Em cada produto, `stockManaged` habilita saldo gerenciado e `trackingMode` é NONE, LOT ou EXPIRY. EXPIRY exige lote e validade; LOT exige lote mas não validade. Validade sem gestão de saldo é permitida. Não confundir lote com SKU ou código de barras.
- Com saldo gerenciado, movimentações mantêm o saldo registrado. A última conferência é uma observação física, nunca uma baixa automática. Sem saldo gerenciado, conferências abastecem diretamente o monitoramento de validade; não existe saldo contábil inventado.
- Atributos estruturados de variante em JSONB inicialmente, sem construir sistema de atributos dinâmicos por segmento. Unidade imutável após movimentação; quantidades armazenadas na unidade base. Conversões de embalagem poderão ser introduzidas por configuração explícita, nunca por inferência.

## 2. ERD lógico

```mermaid
erDiagram
  TENANT ||--o{ MEMBERSHIP : autoriza
  USER_ACCOUNT ||--o{ MEMBERSHIP : possui
  TENANT ||--o{ CATEGORY : cadastra
  TENANT ||--o{ SUPPLIER : cadastra
  TENANT ||--o{ LOCATION : possui
  TENANT ||--o{ PRODUCT : cadastra
  CATEGORY o|--o{ PRODUCT : classifica
  PRODUCT ||--|{ VARIANT : possui
  PRODUCT ||--o| PRODUCT_IMAGE : ilustra
  PRODUCT ||--o| EXPIRATION_POLICY : configura
  VARIANT ||--o{ BATCH : rastreia
  SUPPLIER o|--o{ BATCH : fornece
  LOCATION ||--o{ STOCK_POSITION : localiza
  VARIANT ||--o{ STOCK_POSITION : contabiliza
  BATCH o|--o{ STOCK_POSITION : identifica
  MOVEMENT ||--|{ MOVEMENT_LINE : detalha
  STOCK_POSITION ||--o{ MOVEMENT_LINE : altera
  VARIANT ||--o{ INSPECTION : confere
  BATCH o|--o{ INSPECTION : identifica
  LOCATION ||--o{ INSPECTION : ocorre
  MEMBERSHIP ||--o{ INSPECTION : registra
  LOCATION ||--o{ ALERT : sinaliza
  VARIANT ||--o{ ALERT : sinaliza
  BATCH o|--o{ ALERT : sinaliza
  TENANT ||--o{ API_KEY : credencia
  API_KEY ||--o{ IDEMPOTENCY_RECORD : origina
  TENANT ||--o{ AUDIT_EVENT : registra
```

Relações tenant de tabelas dependentes omitidas acima para legibilidade; todas as entidades de negócio são escopadas. Cardinalidade produto-variante de pelo menos uma é protegida pelo caso de uso transacional, não somente por FK. Produto ativo precisa de pelo menos uma variante ativa. A versão inicial limita a 50 variantes (incluindo arquivadas) por produto para limitar respostas; listagens incluem arquivados e status explícito.

## 3. Dicionário de dados

### Identidade e catálogo

| Tabela | Campos de negócio / restrições |
|---|---|
| tenants | id UUID, name, time_zone IANA, stock_alert_enabled, default_expiration_thresholds, inspection_stale_days, active; fuso usado para datas |
| user_accounts | id UUID, email_normalized UNIQUE global, password_hash, active, created_at; sem senha em texto |
| memberships | tenant_id, user_id, role (OWNER, MANAGER, OPERATOR, VIEWER), active; PK composta; última associação OWNER ativa não pode ser removida |
| membership_invitations | id, tenant_id, email_normalized, role, token_hash UNIQUE, expires_at, used_at, created_by_user_id; uso único, associação somente após comprovação de identidade |
| refresh_sessions | id, tenant_id, user_id, token_hash UNIQUE, family_id, expires_at, revoked_at; FK para membership; rotação |
| categories | id, tenant_id, name, active; nome normalizado único por tenant |
| suppliers | id, tenant_id, name, contact opcional, active |
| products | id, tenant_id, name NOT NULL, description, category_id opcional, stock_managed boolean, tracking_mode, active |
| variants | id, tenant_id, product_id, sku, barcode opcional, base_unit, fractional_allowed, attributes JSONB, active; UNIQUE(tenant_id, sku); SKU normalizado por trim e comparação case-insensitive; índice por barcode; barcode não precisa ser único, busca pode retornar candidatos |
| product_images | id, tenant_id, product_id UNIQUE dentro do tenant, object_key, mime_type, size_bytes, checksum, created_at; referência a arquivo validado |
| locations | id, tenant_id, name, active; UNIQUE(tenant_id, name normalizado) |
| batches | id, tenant_id, variant_id, lot_code, supplier_id opcional, manufactured_on DATE opcional, expires_on DATE opcional, created_at; UNIQUE(tenant_id, variant_id, lower(lot_code)); CHECK validade >= fabricação quando ambas preenchidas |
| expiration_policies | tenant_id, product_id (PK), preventive_days, attention_days, urgent_days, critical_days, stale_days; limites inteiros não negativos e estritamente decrescentes; ausência = configuração da empresa |
| minimum_stock_policies | tenant_id, variant_id, location_id (PK), minimum_quantity; não negativo; somente para saldo gerenciado |

Atributos de datas de criação/alteração e status serão incluídos conforme a responsabilidade da entidade. Arquivamento lógico preserva referências de histórico. Não permitir arquivar item com saldo positivo, pendência ativa ou vínculo operacional necessário sem processo explícito de encerramento.

### Estoque e validade

| Tabela | Campos de negócio / restrições |
|---|---|
| stock_positions | id, tenant_id, variant_id, location_id, batch_id opcional, quantity NUMERIC(19,6), version, updated_at; CHECK quantity >= 0; UNIQUE NULLS NOT DISTINCT(tenant_id, variant_id, location_id, batch_id) |
| movements | id, tenant_id, type (IN, OUT, ADJUST, TRANSFER, DISCARD, RETURN (planejado V6), REVERSAL), reason, occurred_at (instante do registro), actor_type, actor_id, external_reference (planejado V6), reverses_movement_id opcional |
| movement_lines | id, tenant_id, movement_id, position_id, delta NUMERIC(19,6) diferente de zero, quantity_before/after não negativas, allocation (EXPLICIT, FEFO_ASSUMED, NOT_APPLICABLE); after = before + delta |
| inspections | id, tenant_id, variant_id, location_id, batch_id opcional, observed_quantity NUMERIC(19,6) >= 0, observed_at (servidor), observed_by_user_id, stock_managed, notes, sequence_no; registros imutáveis, correção por nova conferência |
| alerts | id, tenant_id, type (EXPIRATION, LOW_STOCK), variant_id, location_id, batch_id opcional, severity, state (OPEN, ACKNOWLEDGED, RESOLVED), episode, opened_at, updated_at, acknowledged_at/by, resolved_at, expires_on, recorded_quantity, observed_quantity, last_inspected_at, stale |
| api_keys | id, tenant_id, label, scopes, active, created_by_user_id, created_at; identidade lógica de integração estável | 
| api_key_credentials | id UUID público, tenant_id, api_key_id, version, secret_hash, created_at, expires_at, revoked_at; versões de credencial para rotação |
| idempotency_records | tenant_id, principal_type, principal_id, operation, idempotency_key (PK composta), request_hash, response_status, movement_id ou inspection_id (FK ao resultado, exatamente um conforme operação), created_at; evento externo adicional com UNIQUE(tenant_id, integration_id, external_event_id) quando aplicável, preservado junto com os movimentos; principal e referências verificados no caso de uso |
| audit_events | id, tenant_id, actor_type, actor_id, action, resource_type, resource_id, request_id, occurred_at, metadata JSONB sanitizado; append-only |

- IDs UUID; coluna tenant_id NOT NULL nas tabelas de negócio; PK id e UNIQUE(tenant_id,id). Referências entre tabelas de tenant usam FK composta (tenant_id, id referenciado), inclusive variante/lote: FK (tenant_id, variant_id, batch_id) para combinação única do lote. Usuários globais acessam dados por membership, não por FK de usuário sozinho.
- Recomenda-se PostgreSQL 16+ para UNIQUE NULLS NOT DISTINCT. NULL apenas em posições sem lote quando tracking_mode = NONE. Campos dependentes de configuração exigem validação transacional; CHECK simples não consulta outra tabela.
- NUMERIC(19,6) e Java BigDecimal; rejeitar escala excessiva e fração quando unidade indivisível; nenhuma conversão silenciosa. DATE para vencimentos e TIMESTAMPTZ para instantes UTC. Índices nas FKs e (tenant_id, variant_id, location_id), (tenant_id, expires_on), (tenant_id, location_id, state), conferência (tenant_id, variant_id, location_id, batch_id, sequence_no DESC), movimentos por tenant e instante. Índice único parcial com NULLS NOT DISTINCT para um alerta ativo por tenant/tipo/variante/local/lote; episódios encerrados permanecem no histórico.

## 4. Consistência de estoque

1. Autenticar e validar empresa, permissão, variante(s), unidade, lote(s), local(is), quantidade e motivo.
2. Na mesma transação, criar posições ausentes com inserção tolerante a conflito, bloqueá-las em ordem estável por chave; para FEFO serializar o conjunto de posições de uma variante/local, inclusive inserções de novos lotes, com trava de uma chave de coordenação estável (V4: linha do tenant com FOR UPDATE, compartilhada com identidade e catálogo; posições também travadas e versionadas).
3. Recalcular saldo sob a trava; rejeitar operação insuficiente (409). Transferências entram e saem na mesma transação; deltas de transferência somam zero.
4. Persistir movimento, linhas, saldo e evento de auditoria; rollback integral em falha. Não atualizar saldo via CRUD de produto.
5. Reversões guardam referência ao original; validar quantidade cumulativa revertida, lote, elegibilidade de retorno e disponibilidade; não editar/apagar histórico. Reposição de lote vencido por reversão é bloqueada na V4; ajuste/descarte ou segregação física explícitos são necessários. Devoluções externas entram na V6 e respeitam reversões anteriores.
6. Integrações: usar chave de idempotência e identificador externo estáveis; serializar disputa com constraint única e comparar hash de payload normalizado. Repetição idêntica devolve resultado original, divergência gera 409. Após revogação/rotação de chave, identificar a integração por principal estável (api_keys.id preservado; credenciais versionadas separadamente), para que a deduplicação não reinicie.

### FEFO e conferência

FEFO só no estoque gerenciado com validade, na saída elegível e sem lote indicado; ordenar por validade, criação, id. Excluir vencidos (expires_on < data local da empresa). Se API receber lote real, usar explicitamente. Sem dados de lote no PDV, alocação é presunção, não garantia física; divergências corrigidas por conferência e ajuste autorizado.

No modo somente validade o funcionário registra produto/variante, local, lote, validade e quantidade observada. Última observação define evidência do saldo físico; observação antiga recebe marca STALE e jamais some por ausência de venda. No modo gerenciado, relatório mostra saldo registrado e observado separadamente: alerta permanece ativo se qualquer evidência positiva atual não reconciliada existir; saldo zero registrado não resolve sozinho uma observação positiva divergente. Uma conferência zero autorizada pode resolver no modo somente validade; no modo gerenciado exige conciliação com saldo zero e última observação zero/ausente. Alertas sem estoque nem observação não são criados apenas pelo cadastro do lote.

O scheduler reavalia a cada 15 minutos por padrão e ao início da aplicação; movimentações/conferências também disparam reavaliação imediata. Dias restantes = expires_on - data local (0 vence hoje; <0 vencido); níveis padrão 30/15/7/1, escalonamento de severidade reabre reconhecimento; reconhecimento não encerra. Não criar duplicatas em reexecução. Cliente consulta alertas persistidos e sinaliza som quando novos/escalonados; restrições de navegador documentadas. Política inicial de conferência desatualizada: 7 dias civis configuráveis, sem esconder alerta.

## 5. Plano de migrations (a executar por etapa)

| Ordem proposta | Entrega |
|---|---|
| V1 | Fundação: proteção do schema e histórico Flyway; nenhuma tabela de negócio |
| V2 | tenants, user_accounts, memberships, membership_invitations, refresh_sessions e auditoria |
| V3 | catálogo, variantes, categorias, fornecedores e imagens |
| V4 | locais, lotes, saldos, movimentos, linhas, idempotência manual e estoque mínimo (necessário ao núcleo de estoques, antes da UI de validades) |
| V5 | políticas de validade, conferências (com idempotência manual) e alertas |
| V6 | integrações, chaves, credenciais versionadas e deduplicação externa (completando reversões externas) — implementada |
| V7+ | índices ou ajustes incrementais guiados por testes/benchmark |

Nomes/ordens exatos serão definidos conforme implementação; migrations publicadas não serão alteradas retroativamente. Flyway roda com usuário de migração separado do usuário operacional. Testar criação de banco vazio e upgrade da versão anterior.

## 6. Aceitação da modelagem

- [x] Catálogo: tenant A não referencia categoria/produto/variante de tenant B por API; FK composta validada.
- [x] Estoque: lote de outra variante é rejeitado.
- [x] Tecido admite 2,500 m; produto por unidade não admite fração.
- [x] Variante sem lote tem somente uma posição por local; duas vendas concorrentes não deixam saldo negativo.
- [x] Conferência sem PDV não inventa saldo gerenciado; divergência é apresentada e reconciliada.
- [x] Limites de validade no fuso da empresa e alerta reexecutado sem duplicação.
- [x] Transferência e reversão auditáveis, idempotência manual não duplica movimento.
- [x] PDF respeita tenant, origem da quantidade, data de emissão e última conferência.

Referências: [PostgreSQL — Constraints](https://www.postgresql.org/docs/16/ddl-constraints.html), [Explicit Locking](https://www.postgresql.org/docs/16/explicit-locking.html).

### Persistência V6 — eventos externos

- `external_events`: ID, tenant, integração lógica, external_id único por integração, tipo, local, referência ao evento original da mesma integração, hash normalizado e instante de aceite.
- `external_event_movements`: lista ordenada de movimentos e SKU original, FKs compostas. Mantém referências para devoluções mesmo se SKU for editado.
- `external_event_retries`: UUID de retry por tenant/integração, inclusive aliases registrados em replays idênticos.
- `integration_movement_requests`: idempotência separada para IN/OUT diretos. Ledger mantém actor_type USER/INTEGRATION e FKs condicionais. Eventos, relações e retries append-only; credenciais mantêm versões históricas.
