# StockFlow — Checklist mestre

Atualizado em 2026-12-22. Ponto de retomada: fase 2, modelagem do banco de dados. Nenhum código executável ainda.

## Fases
- [x] 0. Repositório, licença MIT e workflow CI inicial (execução real pendente).
- [x] 1. Documentação inicial: README, requisitos, regras, HLD, LLD e ADR (revisão contínua).
- [ ] 2. Modelagem: ERD, entidades, cardinalidades, restrições, isolamento tenant, plano de migrations, contratos OpenAPI e modelagem de ameaças.
- [ ] 3. Fundação: Java 21, Spring Boot, Maven, PostgreSQL, Flyway, Docker Compose, configuração externa, testes de integração e CI real.
- [ ] 4. Identidade: empresas, usuários, JWT, RBAC, auditoria e testes de isolamento.
- [ ] 5. Catálogo: produtos, variantes, categorias, fornecedores, unidades, fotos e testes.
- [ ] 6. Estoque: locais, saldos, entradas, saídas, ajustes, transferências, concorrência e estoque mínimo.
- [ ] 7. Validades: lotes opcionais, conferência física, FEFO, descarte, scheduler, alertas e testes de datas.
- [ ] 8. Relatórios: PDF de validade com fotos, urgência e última conferência; estoque, movimentos, perdas; CSV na evolução.
- [ ] 9. Integrações: API keys, escopos, revogação, idempotência, cancelamentos, devoluções e reconciliação.
- [ ] 10. Interface de referência: conferência móvel, fotos, alertas sonoros e acessibilidade.
- [ ] 11. Qualidade e release: testes ponta a ponta, revisão de segurança, desempenho, backup/restauração, documentação de instalação, publicação Docker no GHCR, tag e release v1.0.

## Critério de conclusão
Cada fase requer implementação aplicável, testes aprovados, documentação atualizada e evidência de commit/PR. A fase 0 representa somente configuração inicial do CI; sua validação real ocorre na fase 3. CD entrega imagens, não hospeda SaaS. ADRs propostos devem ser revisados antes da implementação correspondente.

## Rotina de acompanhamento
Ao concluir uma fase, atualizar este checklist no mesmo PR ou commit de encerramento, registrar evidências e pendências, e alterar o ponto de retomada para a próxima tarefa não concluída. Usar Conventional Commits e branches de funcionalidade com revisão por PR nas próximas fases.
