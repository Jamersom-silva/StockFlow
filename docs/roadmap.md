# Roadmap

| Fase | Entrega | Critério de conclusão |
|---|---|---|
| 0 | GitHub e CI inicial | Workflow versionado; execução real pendente de Maven |
| 1 | Documentação | README, requisitos, regras, HLD e ADR versionados e revisados |
| 2 | Modelagem | ERD, migrações planejadas, contratos API e ameaças revisados |
| 3 | Fundação | Java 21, Maven, Spring Boot, PostgreSQL, Flyway, Docker; CI executa testes reais |
| 4 | Identidade e empresas | JWT, RBAC e testes de isolamento |
| 5 | Catálogo | Produtos, variantes, unidades, fotos e testes |
| 6 | Estoque | Movimentos, locais, transferências e testes concorrentes |
| 7 | Validades | Lotes, conferências, alertas persistentes e testes de limites de data |
| 8 | Relatórios | PDF filtrado e validado; CSV na evolução |
| 9 | Integrações | API keys, idempotência e reversões testadas |
| 10 | Interface de referência | Conferência móvel, fotos e alertas sonoros com consentimento |
| 11 | Release | Imagem Docker, documentação de instalação, backup, revisão de segurança |

## Processo
Conventional Commits, branches de funcionalidade e revisão por PR nas próximas fases. Cada entrega inclui testes, documentação e critérios de aceitação. Não marcar funcionalidade como pronta apenas por existir documentação. Publicação GHCR é entrega contínua, não hospedagem SaaS.
