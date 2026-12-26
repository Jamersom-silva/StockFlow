# StockFlow — Conferências e alertas (V5)

O módulo funciona sem PDV, sem nuvem do autor e sem saldo gerenciado. A API mantém evidência física, lê o fuso IANA da empresa e persiste alertas; a interface opcional toca som quando autorizado e aberta (etapa 11). Não confundir notificação persistida com envio de push, e-mail ou som de fundo.

## Configuração
Produtos em modo EXPIRY exigem lote e data de validade. O cadastro do lote, sozinho, não cria alerta. Use `GET /api/v1/products/{id}/expiration-policy` para consultar a política efetiva e `PUT` para alterá-la (OWNER/MANAGER). A configuração específica substitui os limites da empresa, consultáveis e editáveis em `/api/v1/company` pelo OWNER. Valem números inteiros não negativos, estritamente decrescentes; staleDays precisa ser positivo.

```json
{"preventiveDays":30,"attentionDays":15,"urgentDays":7,"criticalDays":1,"staleDays":7}
```

| Dias até a validade (inclusive) | Severidade padrão |
|---|---|
| Mais de 30 | Sem alerta |
| 16–30 | PREVENTIVE (preventivo) |
| 8–15 | ATTENTION (atenção) |
| 2–7 | URGENT (urgente) |
| 0–1 | CRITICAL (crítico) |
| Negativo | EXPIRED (vencido) |

O dia da validade ainda é válido; o dia seguinte é vencido. LOT pode guardar validade opcional, mas somente o modo EXPIRY gera alertas de vencimento. Para operar por validade sem manter saldo, use `stockManaged:false` e `trackingMode:"EXPIRY"`.

## Conferência física
1. Faça login na empresa e selecione variante, local e lote com validade.
2. Cadastre o lote em `POST /api/v1/batches`, se necessário. O código identifica o lote, e não o SKU.
3. Envie a quantidade observada (zero permitido, até 13 dígitos inteiros e 6 decimais; respeite unidade indivisível) como string JSON.

```http
POST /api/v1/inspections
Authorization: Bearer <jwt>
Idempotency-Key: <uuid único desta conferência>
Content-Type: application/json
```

```json
{"variantId":"11111111-1111-4111-8111-111111111111","locationId":"22222222-2222-4222-8222-222222222222","batchId":"33333333-3333-4333-8333-333333333333","observedQuantity":"5","notes":"Conferência da prateleira"}
```

Substitua os UUIDs ilustrativos pelos da instalação. Rastreio NONE não admite lote; LOT/EXPIRY exigem lote. A identidade e o horário vêm do servidor. `POST` retorna 201 e Location; retry idêntico preserva a observação original; payload diferente com a mesma chave retorna 409. Conferências são imutáveis: para corrigir, registre nova conferência com nova chave. `GET /api/v1/inspections` permite filtrar por variante, local, lote; `GET /api/v1/inspections/{id}` consulta registro singular. Limite de corpo JSON de 16 KiB.

### Duas fontes distintas
- Sem estoque gerenciado, a quantidade observada mais recente é a evidência; saldo registrado = null.
- Com estoque gerenciado, as quantidades registrada e observada são independentes. Se uma delas for positiva, mantenha o alerta de validade dentro do intervalo. Mesmo após uma saída FEFO, uma observação positiva pode revelar divergência física. Uma observação zero sem saldo zero não encerra o alerta.
- Para resolver divergência, faça uma nova conferência e, se necessário, ajuste/descarte autorizado. Nada gera baixa de estoque automaticamente.
- A sequência de inserção identifica a última conferência mesmo com empate de relógio. `stale:true` indica observação cuja idade em dias civis atingiu staleDays (padrão 7). Uma observação antiga não é apagada, nem deixa de produzir alerta. Sem conferência, lastInspectedAt é null e stale é false.
- Produto, variante e local com última evidência positiva não podem ser arquivados. Histórico de conferência impede reinterpretação de SKU, unidade, fração e modo de saldo/rastreio.

## Alertas
`GET /api/v1/alerts?state=OPEN&locationId=<uuid>&severity=CRITICAL&page=0&size=20`.
Sem state, retorna OPEN e ACKNOWLEDGED. RESOLVED consulta o histórico; ordenação por severidade desc, atualização desc e UUID. Expiração é por variante, local e lote. Mínimo é por variante/local, sem lote, usando soma do saldo registrado; severidade ATTENTION, limiar estrito (saldo menor que mínimo), política zero desativa, e chave stockAlertEnabled da empresa controla apenas LOW_STOCK. Observações não interferem no alerta de mínimo.

`POST /api/v1/alerts/{id}/acknowledgement` (OWNER/MANAGER/OPERATOR) reconhece um alerta, sem encerrar. Repetição idêntica não muda a data nem cria outro registro; RESOLVED retorna 409. Escalonamento reabre o reconhecimento (mesmo id/episode, severidade mais alta); se o alerta foi resolvido e voltar, um novo id e episode incremental são gravados. Alertas resolvidos permanecem como histórico.

A reavaliação é transacional junto a movimentos, reversões, mínimo, políticas e conferências. O scheduler Spring roda no startup e a cada 15 minutos por padrão, com uma transação e trava por tenant; não depende de internet. O intervalo pode ser ajustado nas propriedades Spring `stockflow.expiration.scan-interval-ms`; o scheduler deve permanecer ativo em produção. Reexecução sem mudança não duplica alerta nem altera updatedAt. A contenção por empresa e o custo da varredura serão medidos antes da v1.0.

## Interface e integração
O futuro cliente autenticado consulta alertas de forma periódica (polling sugerido: 60 s enquanto aberto), identifica novos episódios ou escalonamento via id + episode + severity, e oferece ativação explícita do som (regras de autoplay do navegador), silenciamento e avisos acessíveis. Reconhecimento global não é resolução. Não há som, push ou garantia de aviso com o aplicativo do cliente fechado nesta entrega. Após V6, somente GET /alerts admite API key com alerts:read; conferências, política e reconhecimento continuam exigindo JWT.

## Pontos de validação
Testes cobrem ausência de saldo inventado, rejeição de fração/tenant indevido, retry, permissão do VIEWER, reconhecimento, escalonamento, dia do vencimento, observação antiga, divergência, novo episódio e mínimo de estoque. A restauração coordenada e o benchmark permanecem no roadmap.


## Interface da equipe
A [interface de referência](ui.md) permite registrar conferências no celular e reconhecer alertas. O som é opcional e ocorre durante a consulta periódica enquanto a aba estiver aberta; não há notificação de fundo garantida. O backend permanece a fonte de verdade.
