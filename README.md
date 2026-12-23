# StockFlow

Open-source, self-hosted REST API for inventory, batch tracking and expiration management.

## Visão
Evolução conceitual de um projeto acadêmico de controle de estoque para uma API reutilizável por diferentes segmentos comerciais. Cada organização instala e administra sua própria infraestrutura, sem dependência de um servidor do autor.

## Status
Modelagem, fundação, identidade, catálogo, estoque e validades aprovados ([PR #1](https://github.com/Jamersom-silva/StockFlow/pull/1), [PR #2](https://github.com/Jamersom-silva/StockFlow/pull/2), [PR #3](https://github.com/Jamersom-silva/StockFlow/pull/3), [PR #4](https://github.com/Jamersom-silva/StockFlow/pull/4), [PR #5](https://github.com/Jamersom-silva/StockFlow/pull/5), [PR #6](https://github.com/Jamersom-silva/StockFlow/pull/6)). O módulo de relatórios acrescenta exportação PDF/CSV de validades, estoque, movimentos, perdas e conferências. API keys, interface sonora e release de produção permanecem planejados.

## Funcionalidades implementadas e planejadas
- Catálogo com variantes, unidades e fotos opcionais (implementado).
- Estoque multiempresa e múltiplos locais, movimentações auditáveis e mínimo de estoque (implementado).
- Lotes, datas de validade, conferência física manual e alertas persistidos configuráveis (implementados).
- Relatórios PDF/CSV de validade (PDF com foto), estoque, movimentações, perdas e conferências (implementados).
- Integração opcional com PDV/ERP, API keys e idempotência.
- Interface de referência futura com alertas sonoros.

## Stack
Java 21, Spring Boot 4.1.4, Spring Security, PostgreSQL 16, Flyway, Apache PDFBox 3.0.8, Maven 3.9, springdoc-openapi 3.2.1, Docker Compose, JUnit e Testcontainers.

## Fundação local

Pré-requisito: Docker e Docker Compose. No terminal, clone o repositório e entre na pasta:

```bash
git clone https://github.com/Jamersom-silva/StockFlow.git
cd StockFlow
cp .env.example .env
# No Windows PowerShell: Copy-Item .env.example .env
```

Edite `.env` e defina três senhas diferentes, fortes e exclusivas para bootstrap, aplicação e migrations. Não publique `.env`. Para habilitar Swagger somente localmente, escolha `STOCKFLOW_DOCS_ENABLED=true`.

```bash
docker compose up --build -d
docker compose ps
curl http://localhost:8080/actuator/health
```

A API atende apenas em localhost por padrão. PostgreSQL não é publicado na rede do host. O health retorna estado agregado; a documentação gerada fica em `/swagger-ui.html` e `/v3/api-docs` quando habilitada (exibe os controllers implementados; o contrato de planejamento contém 58 operações). Identidade, catálogo, estoque, validades e relatórios estão disponíveis conforme autenticação e papel; rotas futuras permanecem bloqueadas. Consulte o [guia de identidade](docs/identity.md) para provisionar a primeira empresa e obter tokens. Consulte o [guia de catálogo](docs/catalog.md) para criar produtos e fotos e o [guia de estoque](docs/inventory.md) para movimentações e o [guia de validades](docs/expiration.md) para conferências e alertas e o [guia de relatórios](docs/reports.md) para exportações PDF/CSV. Preserve os volumes `postgres-data`, `jwt-keys` e `product-images` para backup. Para parar: `docker compose down` (preserva os dados). Não use `down -v` em instalação com dados importantes.

Para desenvolver Java localmente, utilize JDK 21 e Maven 3.9.x; `mvn test` roda os testes isolados e `mvn verify` também exige Docker para Testcontainers. Veja [guia da fundação](docs/foundation.md).

## Documentação
- [Requisitos](docs/requirements.md)
- [Regras de negócio](docs/business-rules.md)
- [System Design](docs/system-design.md)
- [Modelo de domínio e banco](docs/data-model.md)
- [Contratos da API](docs/api-contracts.md) · [OpenAPI inicial](docs/openapi.json)
- [Segurança e ameaças](docs/security-design.md)
- [Fundação técnica](docs/foundation.md)
- [Identidade e autenticação](docs/identity.md)
- [Catálogo de produtos e fotos](docs/catalog.md)
- [Gestão de estoque](docs/inventory.md)
- [Validades, conferências e alertas](docs/expiration.md)
- [Relatórios PDF e CSV](docs/reports.md)
- [Roadmap](docs/roadmap.md)
- [Decisões arquiteturais](docs/adr/0001-architecture.md)

## CI/CD
O workflow executa `mvn clean verify`, valida o contrato OpenAPI e testa a instalação Docker Compose. A publicação de imagens versionadas no GHCR continua planejada. Consulte [Actions](https://github.com/Jamersom-silva/StockFlow/actions) para resultados de cada execução.

## Contribuições
Discussões e propostas podem ser registradas em issues. Alterações devem incluir testes quando aplicáveis e documentação atualizada.

## Licença
[MIT](LICENSE) — Jamersom Silva.
