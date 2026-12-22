# StockFlow

Open-source, self-hosted REST API for inventory, batch tracking and expiration management.

## Visão
Evolução conceitual de um projeto acadêmico de controle de estoque para uma API reutilizável por diferentes segmentos comerciais. Cada organização instala e administra sua própria infraestrutura, sem dependência de um servidor do autor.

## Status
Em planejamento. A documentação inicial e o workflow CI estão versionados; a aplicação, testes reais, instalação Docker e publicação de imagens ainda não estão disponíveis.

## Funcionalidades planejadas
- Catálogo com variantes, unidades e fotos opcionais.
- Estoque multiempresa e múltiplos locais, movimentações auditáveis.
- Lotes e validades opcionais, conferência física manual, alertas configuráveis.
- Relatórios PDF de validade com foto, produto, lote, quantidade, urgência e última conferência.
- Integração opcional com PDV/ERP, API keys e idempotência.
- Interface de referência futura com alertas sonoros.

## Stack planejada
Java 21, Spring Boot, Spring Security, PostgreSQL, Flyway, Maven, OpenAPI, Docker, JUnit, Testcontainers e GitHub Actions.

## Documentação
- [Requisitos](docs/requirements.md)
- [Regras de negócio](docs/business-rules.md)
- [System Design](docs/system-design.md)
- [Modelo de domínio e banco](docs/data-model.md)
- [Contratos da API](docs/api-contracts.md) · [OpenAPI inicial](docs/openapi.json)
- [Segurança e ameaças](docs/security-design.md)
- [Roadmap](docs/roadmap.md)
- [Decisões arquiteturais](docs/adr/0001-architecture.md)

## CI/CD
O workflow CI executará Maven verify quando o projeto Maven existir. Até lá, a etapa de build é explicitamente ignorada. A publicação de imagens versionadas no GHCR está planejada.

## Contribuições
Discussões e propostas podem ser registradas em issues. Alterações devem incluir testes quando aplicáveis e documentação atualizada.

## Licença
[MIT](LICENSE) — Jamersom Silva.
