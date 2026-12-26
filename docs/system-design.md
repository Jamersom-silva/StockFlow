# System Design v0.2

## HLD
```mermaid
flowchart TD
  UI[Interface web ou mobile] -->|HTTPS| API[REST API]
  PDV[PDV ou ERP opcional] -->|HTTPS| API
  API --> SEC[Spring Security: JWT e API Keys]
  SEC --> APP[Monolito modular Spring Boot]
  APP --> DB[(PostgreSQL)]
  APP --> IMG[(Volume persistente de imagens)]
  APP --> PDF[Gerador PDF e CSV]
  SCH[Scheduler interno] --> APP
  APP -->|Alertas REST ou SSE futuro| UI
```
Tudo executado na infraestrutura do instalador. Scheduler e gerador de relatórios são componentes internos, não serviços separados. HTTPS via proxy do instalador em produção.

## Módulos
identity/tenant: autenticação e contexto; catalog: produtos, variantes, categorias, fornecedores e fotos; inventory: locais, saldos e movimentos; batch: lotes; expiration: conferências e alertas; integration: contratos externos e idempotência; reporting: consultas e exportação; audit: rastreabilidade.

## LLD
Adaptadores HTTP e persistência implementam portas do núcleo. Casos de uso coordenam transações e domínio. Dependências apontam para o núcleo; módulos interagem por interfaces explícitas, não por acesso arbitrário a repositórios alheios.

## Fluxo de validade
```mermaid
sequenceDiagram
  participant F as Funcionario
  participant A as API
  participant D as PostgreSQL
  participant S as Scheduler
  F->>A: Registrar conferencia
  A->>D: Persistir observacao
  S->>D: Consultar lotes elegiveis
  S->>D: Atualizar alertas sem duplicacao
  F->>A: Consultar alertas
  A-->>F: Alertas e severidade
  Note over F: Interface pode tocar som
```

## Persistência e consistência
Banco compartilhado com tenant_id, chaves e referências compostas por tenant, consultas escopadas e testes negativos. RLS será avaliado como defesa adicional. Saldo e movimento na mesma transação; bloqueio de linhas ou atualização condicional, ordem estável para transferências. Idempotência com restrição única por tenant e integração. Scheduler usa atualização idempotente e recuperação após reinício.

## Modelagem detalhada
- [Modelo de domínio e persistência](data-model.md): entidades, ERD, integridade e migrations V1–V6.
- [Contratos REST](api-contracts.md) e [OpenAPI inicial](openapi.json): 60 operações implementadas, schemas e erros. Contratos revisados por módulo.
- [Segurança e ameaças](security-design.md): RBAC, identidade de integração, limites e cenários de teste.

O produto pode ter estoque gerenciado desativado e validade habilitada. Nesse caso, conferências são evidência física, sem saldo fictício. No modo gerenciado, ambas as quantidades permanecem distintas.

## Operação
Docker Compose com API e PostgreSQL, volumes de banco e imagens, configuração por ambiente. PDFBox gera PDFs localmente; limites de exportação existem e estratégia assíncrona permanece futura. CI existente; CD futuro publica imagem versionada no GHCR. Sem servidor central obrigatório.

## Fundação técnica
A modelagem foi incorporada no PR #1. Na etapa 04, o Compose sobe PostgreSQL 16 e Spring Boot 4.1.4; o acesso de execução é distinto do papel de migrations. A segurança inicial bloqueia todas as rotas de negócio até a etapa de identidade. [Guia da fundação](foundation.md).

## Pendências
Completar interface de referência e release, validar os resultados do pipeline, testes de carga, validação de RLS, procedimento de backup/restauração e política de retenção.

## Integração PDV (V6)

```mermaid
sequenceDiagram
  participant PDV as PDV (fila durável)
  participant SEC as Spring Security / API Key
  participant INT as SaleEventService
  participant EST as InventoryService
  participant DB as PostgreSQL
  PDV->>SEC: Venda confirmada + X-API-Key + UUID retry
  SEC->>INT: Identidade lógica e escopo explícito
  INT->>DB: Trava tenant e revalida credencial
  alt Evento novo
    INT->>EST: Aplicar todos os itens
    EST->>DB: Saldos, movimentos, auditoria, alertas
    INT->>DB: Evento, relações e retry na mesma transação
  else Replay equivalente
    INT->>DB: Ler resultado persistido
  end
  INT-->>PDV: 201 + IDs dos movimentos
```

Em falha, a transação é revertida; o PDV mantém a fila e reconcilia pelo ID externo. Consulte [guia de integrações](integrations.md).


## Interface de referência
Navegador (HTML/CSS/JS servido no mesmo Spring Boot) → adaptador /ui/session (cookie refresh) → IdentityService; navegador → /api/v1 com JWT Bearer em memória → módulos existentes → PostgreSQL. O som é emitido no navegador após consentimento, a partir de polling dos alertas persistidos. A UI pode ser desabilitada sem retirar a API de terceiros. Ver [guia da UI](ui.md).
