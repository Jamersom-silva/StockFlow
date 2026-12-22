# StockFlow — Checklist mestre

Atualizado em 2026-12-22. Ponto de retomada: fase 3 (etapa 04 do chat), fundação Java. Modelagem aprovada e incorporada à main no PR #1.

## Fases
- [x] 0. Repositório, licença MIT e workflow CI inicial (execução real pendente).
- [x] 1. Documentação inicial: README, requisitos, regras, HLD, LLD e ADR (revisão contínua).
- [x] 2. Modelagem: ERD, entidades, cardinalidades, restrições, isolamento tenant, plano de migrations, contratos OpenAPI e modelagem de ameaças.
- [ ] 3. Fundação: Java 21, Spring Boot, Maven, PostgreSQL, Flyway, Docker Compose, configuração externa, testes de integração e CI real.
- [ ] 4. Identidade: empresas, usuários, JWT, RBAC, auditoria e testes de isolamento.
- [ ] 5. Catálogo: produtos, variantes, categorias, fornecedores, unidades, fotos e testes.
- [ ] 6. Estoque: locais, saldos, entradas, saídas, ajustes, transferências, concorrência e estoque mínimo.
- [ ] 7. Validades: lotes opcionais, conferência física, FEFO, descarte, scheduler, alertas e testes de datas.
- [ ] 8. Relatórios: PDF de validade com fotos, urgência e última conferência; estoque, movimentos, perdas; CSV na evolução.
- [ ] 9. Integrações: API keys, escopos, revogação, idempotência, cancelamentos, devoluções e reconciliação.
- [ ] 10. Interface de referência: conferência móvel, fotos, alertas sonoros e acessibilidade.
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
- [ ] Confirmar Maven verify/Testcontainers e smoke test Docker Compose pelo CI (Docker não disponível no ambiente local de validação).
- [ ] Incorporar PR de fundação e avançar para identidade na etapa 05.

## Critério de conclusão
Cada fase requer implementação aplicável, testes aprovados, documentação atualizada e evidência de commit/PR. A fase 0 representa somente configuração inicial do CI; sua validação real ocorre na fase 3. CD entrega imagens, não hospeda SaaS. ADRs propostos devem ser revisados antes da implementação correspondente.

## Rotina de acompanhamento
Ao concluir uma fase, atualizar este checklist no mesmo PR ou commit de encerramento, registrar evidências e pendências, e alterar o ponto de retomada para a próxima tarefa não concluída. Usar Conventional Commits e branches de funcionalidade com revisão por PR nas próximas fases.
