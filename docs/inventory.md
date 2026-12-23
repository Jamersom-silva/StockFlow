# StockFlow — Gestão de estoque

O saldo contábil é mantido pela API de movimentações. O catálogo não recebe quantidades. Para produtos com validade sem saldo gerenciado, cadastre os lotes; a conferência física e os alertas estão disponíveis na V5 (ver [guia](expiration.md)).

## Operações disponíveis

Base /api/v1; todas exigem Bearer JWT da empresa. OWNER, MANAGER, OPERATOR e VIEWER podem consultar. OWNER/MANAGER gerenciam os locais, mínimo de estoque, ajustes, descartes e reversões; OPERATOR também cadastra lote e registra entradas, saídas e transferências ordinárias.

| Método e rota | Finalidade |
|---|---|
| GET/POST /locations | Listar/criar locais (cada empresa começa com Principal) |
| PATCH /locations/{id} | Editar ou arquivar local |
| GET/POST /batches | Listar/criar lote, sem alterar saldo |
| GET /batches/{id} | Consultar lote |
| GET /inventory | Consultar posições, filtros variantId/locationId/batchId |
| GET/PUT /variants/{id}/minimum-stock/{locationId} | Consultar ou definir mínimo |
| GET/POST /movements | Listar ou registrar movimento |
| GET /movements/{id} | Consultar movimento e linhas |
| POST /movements/{id}/reversals | Registrar compensação total ou parcial |

Listas têm page/size (0/20, máximo 100) e ordem estável. Posições com zero são preservadas; antes da primeira movimentação, a posição não existe. Não existe DELETE ou PUT de movimento. Forneça o ID do local, variante e, quando aplicável, lote da empresa ativa.

## Exemplo de entrada

POST /api/v1/movements; Content-Type: application/json; Authorization: Bearer token; Idempotency-Key: UUID gerado pelo cliente (guardar para retry).

```json
{
  "type": "IN",
  "variantId": "11111111-1111-4111-8111-111111111111",
  "locationId": "22222222-2222-4222-8222-222222222222",
  "quantity": "10.500",
  "reason": "Recebimento de mercadoria"
}
```

IDs acima são ilustrativos: selecione IDs reais na sua instalação. Quantidade é string decimal positiva em unidade base, sem notação científica ou arredondamento. Até 13 dígitos inteiros e seis decimais (NUMERIC(19,6)); variante indivisível não aceita fração. Mínimo de estoque permite zero, que desativa a política. O alerta de mínimo é reavaliado na V5, na mesma transação.

| Tipo | Efeito | Campos adicionais |
|---|---|---|
| IN | Soma quantidade | batchId quando rastreado |
| OUT | Subtrai quantidade | batchId obrigatório para LOT, opcional para EXPIRY (FEFO) |
| ADJUST | Ajusta por delta, não por saldo absoluto | adjustmentDirection INCREASE/DECREASE e batchId se rastreado |
| TRANSFER | Subtrai origem e soma destino na mesma transação | destinationLocationId diferente; batchId se rastreado |
| DISCARD | Subtrai por descarte | batchId se rastreado |

Motivo obrigatório em todos os tipos. Campos incompatíveis com uma operação são rejeitados. A origem/destino e a variante/produto devem estar ativos, e stockManaged deve ser true. Produto NONE não admite lote; LOT admite lote com validade opcional; EXPIRY exige lote com data de validade. Código de lote é único por empresa/variante sem diferenciar maiúsculas; lote não pode ser editado depois de criado; fornecedor arquivado não pode receber novo vínculo.

## FEFO e vencimento

Para OUT de EXPIRY sem batchId, seleciona lotes com saldo positivo não vencidos em ordem de validade, criação e UUID. Cada linha registra FEFO_ASSUMED (presunção de retirada física); com lote informado, EXPLICIT; sem rastreio, NOT_APPLICABLE. Uma movimentação admite até 100 linhas; se a quantidade exigir mais lotes, a operação inteira falha para que o operador a divida.

Data de validade é inclusive no fuso IANA da empresa. IN e OUT comuns de lote vencido retornam conflito. Ajuste físico e descarte autorizado podem registrar mercadoria vencida realmente encontrada; transferência explícita pode mover mercadoria vencida entre locais para segregação física, sem torná-la elegível para OUT. Validade sem saldo gerenciado nunca inventa uma posição de estoque.

## Reversão compensatória

POST /api/v1/movements/{id}/reversals com novo Idempotency-Key, razão e lista de posições do movimento original:

```json
{
  "reason": "Corrigir quantidade informada",
  "lines": [
    {"positionId": "33333333-3333-4333-8333-333333333333", "quantity": "2"}
  ]
}
```

O servidor inverte os deltas do original; limita total acumulado por posição à quantidade original; valida saldo atual e elegibilidade. Transferências exigem as duas posições e quantidades iguais, inclusive em parcial. Reversão de reversão não é permitida (use ajuste autorizado). Por segurança, reposição de saldo vencido por reversão é bloqueada; o gestor deve usar um processo físico explícito de ajuste/descarte/segregação. Não existe fluxo de devoluções PDV nesta etapa.

## Consistência e idempotência

- Begin: JWT e associação vigente; lock de linha da empresa com FOR UPDATE (escritas), FOR SHARE (leituras). A trava também coordena catálogo e identidade para impedir mudanças concorrentes de direitos e unidade. Operações de empresas distintas podem progredir em paralelo.
- Posição única (tenant/variante/local/lote, inclusive lote NULL), aumento de versão e validação de saldo >= 0; FKs compostas impedem associações cruzadas. Se qualquer linha falhar, rollback integral, inclusive novas posições.
- Movimentos, linhas e idempotency_records não recebem UPDATE/DELETE pelo papel operacional; auditoria é append-only. Registros preservam delta, antes/depois, posição, ator, motivo, instante e referência de reversão.
- Chave UUID escopada por empresa, usuário e operação (MOVEMENT ou REVERSAL). Hash do conteúdo normalizado (decimais e ordem das linhas) e referência da resposta são gravados na mesma transação. Repetição idêntica retorna 201 e o mesmo movimento; chave reapresentada com conteúdo diferente gera 409. Falhas não consomem a chave; não reutilizar a chave para uma intenção diferente. Até a política de retenção da v1.0, os registros são conservados sem expiração automática.
- Locks por empresa são conservadores e reduzem throughput de escrita dentro da mesma empresa. Benchmark, contenção e eventual refinamento da trava são pendências antes de escala horizontal de alto volume.

## Proteções de catálogo

Arquivar produto, variante ou local com saldo positivo ou mínimo positivo é bloqueado; preserve pelo menos um local ativo. SKU, unidade e fração não podem mudar após movimento, conferência ou política de mínimo positiva; habilitação de saldo/rastreio não muda após histórico ou mínimo, e rastreio não muda depois de lote cadastrado. A V5 impede arquivamento com última evidência física positiva e mudança de habilitação de saldo/rastreio após conferência; ajuste é independente de conferência física.

Referências: [PostgreSQL locks](https://www.postgresql.org/docs/16/explicit-locking.html), [PostgreSQL constraints](https://www.postgresql.org/docs/16/ddl-constraints.html).
