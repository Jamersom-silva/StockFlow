# StockFlow — Checklist mestre

Atualizado em 2026-12-26. Ponto de retomada: fase 11 (etapa 12 do chat), qualidade e release. Interface incorporada à main no PR #9.

## Fases
- [x] 0. Repositório, licença MIT e workflow CI inicial (validado na fase 3).
- [x] 1. Documentação inicial: README, requisitos, regras, HLD, LLD e ADR (revisão contínua).
- [x] 2. Modelagem: ERD, entidades, cardinalidades, restrições, isolamento tenant, plano de migrations, contratos OpenAPI e modelagem de ameaças.
- [x] 3. Fundação: Java 21, Spring Boot, Maven, PostgreSQL, Flyway, Docker Compose, configuração externa, testes de integração e CI real.
- [x] 4. Identidade: empresas, usuários, JWT, RBAC, auditoria e testes de isolamento.
- [x] 5. Catálogo: produtos, variantes, categorias, fornecedores, unidades, fotos e testes.
- [x] 6. Estoque: locais, saldos, entradas, saídas, ajustes, transferências, concorrência e estoque mínimo.
- [x] 7. Validades: lotes opcionais, conferência física, FEFO, descarte, scheduler, alertas e testes de datas.
- [x] 8. Relatórios: PDF de validade com fotos, urgência e última conferência; estoque, movimentos, perdas e conferências; CSV.
- [x] 9. Integrações: API keys, escopos, revogação, idempotência, cancelamentos, devoluções e reconciliação.
- [x] 10. Interface de referência: conferência móvel, fotos, alertas sonoros e acessibilidade.
- [ ] 11. Qualidade e release: testes ponta a ponta, revisão de segurança, desempenho, backup/restauração, documentação de instalação, publicação Docker no GHCR, tag e release v1.0.

## Checkpoint da fase 2 (etapa 03 do chat)
- [x] Proposta de ERD, dicionário, cardinalidades, consistência, tenant e migrations: [modelo](data-model.md).
- [x] Proposta de contratos REST e OpenAPI inicial (58 operações): [contratos](api-contracts.md).
- [x] Proposta de RBAC, segurança e ameaças: [segurança](security-design.md).
- [x] Revisão e aprovação da proposta pelo mantenedor; [PR #1](https://github.com/Jamersom-silva/StockFlow/pull/1) incorporado. Verificação estrutural local: 58 operações e schemas; detalhes revisados por módulo.
- [x] Lint formal OpenAPI 3.1 com openapi-spec-validator 0.7.2 (validado localmente). Testes de conformidade dos controllers serão adicionados nos módulos posteriores.

## Checkpoint da fase 3 (etapa 04 do chat)
- [x] Projeto Maven Java 21, Spring Boot, Spring Security fail-closed, Actuator, Swagger opt-in, PostgreSQL e Flyway.
- [x] Dockerfile sem root, Compose local, credenciais separadas, .env.example e .gitignore.
- [x] Testes unitários e integração com Testcontainers versionados; pipeline Maven e smoke Docker ativados.
- [x] Validação local: JDK 21, Maven 3.9.11, três testes Maven aprovados, JAR empacotado, startup e health UP com PostgreSQL 16.16 nativo, V1 aplicada, papel runtime sem CREATE ou SELECT no histórico, Swagger opt-in e rota de negócio 403.
- [x] Maven verify/Testcontainers e smoke test Docker Compose aprovados pelo CI da fundação.
- [x] Incorporar [PR #2](https://github.com/Jamersom-silva/StockFlow/pull/2) de fundação e avançar para identidade na etapa 05.

## Checkpoint da fase 4 (etapa 05 do chat)
- [x] Migration V2 de empresas, contas, associações, convites, sessões e auditoria.
- [x] Bootstrap local, JWT RS256, senhas Argon2id, convites, refresh rotativo, RBAC e auditoria.
- [x] 11 operações da API de identidade e testes de isolamento, papéis, tokens e revogação versionados.
- [x] [PR #3](https://github.com/Jamersom-silva/StockFlow/pull/3) incorporado; [CI de identidade](https://github.com/Jamersom-silva/StockFlow/actions/runs/51174514161) aprovado.
- [ ] Antes da v1.0: revisão de segurança, política de retenção, rotação de chaves, rate limit compartilhado se necessário e avaliação de RLS.

## Checkpoint da fase 5 (etapa 06 do chat)
- [x] Migration V3: categorias, fornecedores, produtos, variantes, referências privadas de foto e constraints de tenant.
- [x] 17 operações REST de catálogo, filtros, paginação e RBAC; produto com variante inicial transacional.
- [x] Arquivamento lógico, SKU e categoria únicos por empresa, unidade/fração e atributos, upload JPEG/PNG validado.
- [x] Testes de segurança HTTP, isolamento, invariantes e fotos versionados; smoke Compose ampliado.
- [x] [PR #4](https://github.com/Jamersom-silva/StockFlow/pull/4) incorporado; [CI de catálogo](https://github.com/Jamersom-silva/StockFlow/actions/runs/51178746729) aprovado.
- [ ] Antes da v1.0: teste de restauração coordenada banco/fotos, quotas e retenção/limpeza de arquivos órfãos.

## Checkpoint da fase 6 (etapa 07 do chat)
- [x] Migration V4: locais (incluindo padrão/backfill), lotes, posições, movimentos, linhas, idempotência manual e políticas de mínimo.
- [x] 13 operações de estoque: entradas/saídas/ajustes/transferências/descartes, reversões, FEFO, consulta paginada.
- [x] RBAC, proteção contra saldo negativo, histórico append-only, guarda de catálogo, idempotência e concorrência.
- [x] Testes locais e de integração versionados, smoke Docker ampliado, contrato e guia de uso atualizados.
- [x] [PR #5](https://github.com/Jamersom-silva/StockFlow/pull/5) incorporado; [CI de estoque](https://github.com/Jamersom-silva/StockFlow/actions/runs/51184219502) aprovado.
- [ ] Antes da v1.0: benchmark de contenção por tenant, política de retenção de idempotência e testes de restauração. V5 adiciona invariantes de observações/alertas e reavaliação imediata de estoque/validade.

## Checkpoint da fase 7 (etapa 08 do chat)
- [x] Migration V5: política por produto, conferência imutável, evidência recente, idempotência e alertas persistidos.
- [x] Sete novas operações REST, RBAC, isolamento tenant, severidade configurável, reconhecimento e episódios.
- [x] Reavaliação no startup/periódica e junto a movimentações, conferências, políticas e mínimo local.
- [x] Guia de validades, contrato OpenAPI, testes de integração e smoke Compose ampliados.
- [x] [PR #6](https://github.com/Jamersom-silva/StockFlow/pull/6) incorporado; [CI de validades](https://github.com/Jamersom-silva/StockFlow/actions/runs/51315601240) aprovado.
- [ ] Antes da v1.0: benchmark de reavaliação e contenção, restauração/reinício, retenção de histórico e observabilidade.

## Checkpoint da fase 8 (etapa 09 do chat)
- [x] Cinco operações REST para relatórios PDF/CSV; consulta de validades e estoque corrente, históricos por período.
- [x] PDF com fotos privadas, fonte incorporada, paginação e cabeçalho de filtros; CSV protegido contra fórmulas.
- [x] Isolamento tenant, RBAC, limites de linhas, fotos, bytes, concorrência, período e orçamento de tempo.
- [x] Testes de exportação, segurança e integração; contrato, guia e smoke Compose ampliados.
- [x] [PR #7](https://github.com/Jamersom-silva/StockFlow/pull/7) incorporado; [CI de relatórios](https://github.com/Jamersom-silva/StockFlow/actions/runs/51319732187) aprovado.
- [ ] Antes da v1.0: benchmark de exportação, dependências e observabilidade.

## Checkpoint da fase 9 (etapa 10 do chat)
- [x] V6: chaves lógicas, credenciais HMAC versionadas, ledger com identidade de integração, eventos e retries imutáveis.
- [x] OWNER emite/lista/revoga/rotaciona; escopos limitados em leituras e IN/OUT; JWT + API key rejeitados.
- [x] Venda atômica multi-item, FEFO, deduplicação dupla, compensações cumulativas e consulta para reconciliação.
- [x] Testes HTTP, PostgreSQL e smoke Compose ampliados; guia de integração e OpenAPI atualizados.
- [x] [PR #8](https://github.com/Jamersom-silva/StockFlow/pull/8) incorporado à main.
- [ ] Antes da v1.0: benchmark de PDV/FEFO, quotas compartilhadas conforme instalação, backup/rotação e observabilidade.

## Checkpoint da fase 10 (etapa 11 do chat)
- [x] Interface responsiva self-hosted para catálogo, fotos, estoque, conferências, alertas e relatórios.
- [x] Sessão de navegador com cookie refresh HttpOnly, JWT em memória, proteção de origem e CSP.
- [x] Alertas sonoros explícitos, deduplicação por episódio/severidade e indicação de falha de polling.
- [x] Testes Java/JavaScript e smoke Playwright versionados, guia de instalação e limites documentados.
- [x] [PR #9](https://github.com/Jamersom-silva/StockFlow/pull/9) incorporado; [CI da UI](https://github.com/Jamersom-silva/StockFlow/actions/runs/51952303046) aprovado.
- [ ] Antes da v1.0: revisão de acessibilidade, segurança em proxy HTTPS real, testes de carga e release.

## Checkpoint da fase 11 (etapa 12 do chat)
- [x] Hardening: normalização de caminhos das guardas, concorrência de hash Argon2 limitada, limites do servidor e telemetria sem credenciais.
- [x] Backup coordenado de PostgreSQL, chave e fotos, manifesto, proteção contra restauração em destino ocupado e testes de corrupção/restore.
- [x] Benchmark pequeno documentado, testes de idempotência e isolamento; SBOM CycloneDX e Dependabot.
- [x] Versões 1.0.0 alinhadas, changelog, instruções de operação e release; workflow com publicação condicionada à tag e CI.
- [ ] Revisão e merge do PR final, CI da main.
- [ ] Tag v1.0.0, validação de publicação GHCR, visibilidade pública e GitHub Release.
- [ ] Evolução pós-v1: teste de carga representativo, pentest independente, CVE scan contínuo, retenção específica por instalação, rotação transparente, alta disponibilidade, quotas distribuídas e avaliação de RLS.

## Critério de conclusão
Cada fase requer implementação aplicável, testes aprovados, documentação atualizada e evidência de commit/PR. A fase 0 representa somente configuração inicial do CI; sua validação real ocorre na fase 3. CD entrega imagens, não hospeda SaaS. ADRs propostos devem ser revisados antes da implementação correspondente.

## Rotina de acompanhamento
Ao concluir uma fase, atualizar este checklist no mesmo PR ou commit de encerramento, registrar evidências e pendências, e alterar o ponto de retomada para a próxima tarefa não concluída. Usar Conventional Commits e branches de funcionalidade com revisão por PR nas próximas fases.
