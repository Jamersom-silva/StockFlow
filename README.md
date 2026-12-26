# StockFlow

Open-source, self-hosted REST API for inventory, batch tracking and expiration management.

## Visão
Evolução conceitual de um projeto acadêmico de controle de estoque para uma API reutilizável por diferentes segmentos comerciais. Cada organização instala e administra sua própria infraestrutura, sem dependência de um servidor do autor.

## Status
Modelagem, fundação, identidade, catálogo, estoque, validades, relatórios, integrações e interface aprovados (PRs #1–#9). A versão 1.0.0 é preparada com testes, recuperação e publicação versionada; a tag e imagem estão disponíveis somente após a conclusão do pipeline de release.

## Funcionalidades implementadas e planejadas
- Catálogo com variantes, unidades e fotos opcionais (implementado).
- Estoque multiempresa e múltiplos locais, movimentações auditáveis e mínimo de estoque (implementado).
- Lotes, datas de validade, conferência física manual e alertas persistidos configuráveis (implementados).
- Relatórios PDF/CSV de validade (PDF com foto), estoque, movimentações, perdas e conferências (implementados).
- Integração opcional com PDV/ERP, API Keys, idempotência durável e compensações (contrato implementado; adaptação ao sistema externo é necessária).
- Interface de referência responsiva em português, fotos, conferências e alertas sonoros opcionais (implementado; exige aba ativa ou aberta).

## Stack
Java 21, Spring Boot 4.1.4, Spring Security, PostgreSQL 16, Flyway, Apache PDFBox 3.0.8, Maven 3.9, springdoc-openapi 3.2.1, Docker Compose, JUnit e Testcontainers.

## Instalação self-hosted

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

A API atende apenas em localhost por padrão. PostgreSQL não é publicado na rede do host. O health retorna estado agregado; a documentação gerada fica em `/swagger-ui.html` e `/v3/api-docs` quando habilitada (exibe os controllers implementados; o contrato de planejamento contém 60 operações). Identidade, catálogo, estoque, validades, relatórios e integrações estão disponíveis conforme autenticação e papel; rotas futuras permanecem bloqueadas. Consulte o [guia de identidade](docs/identity.md) para provisionar a primeira empresa e obter tokens. Consulte o [guia de catálogo](docs/catalog.md) para criar produtos e fotos e o [guia de estoque](docs/inventory.md) para movimentações e o [guia de validades](docs/expiration.md) para conferências e alertas e o [guia de relatórios](docs/reports.md) para exportações PDF/CSV. Consulte [integrações](docs/integrations.md) para API Keys e PDV. Preserve os volumes `postgres-data`, `jwt-keys` e `product-images`. Após o primeiro boot, desabilite a geração automática com `STOCKFLOW_JWT_INITIALIZE=false`. Faça [backup coordenado e restauração em destino isolado](docs/operations.md). Para parar: `docker compose down` (preserva os dados). Não use `down -v` em instalação com dados importantes.

Para desenvolver Java localmente, utilize JDK 21 e Maven 3.9.x; `mvn test` roda os testes isolados e `mvn verify` também exige Docker para Testcontainers. Veja [guia da fundação](docs/foundation.md).

Abra também `http://localhost:8080/ui/` (ou a porta configurada) após provisionar a empresa. Leia o [guia da interface](docs/ui.md) para configuração de HTTPS, acesso móvel e limites dos alertas sonoros. A REST API pode ser instalada sem a interface.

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
- [API Keys e integração com PDV/ERP](docs/integrations.md)
- [Interface de referência](docs/ui.md)
- [Operação, backup e restauração](docs/operations.md)
- [Processo de release e instalação da imagem](docs/release.md)
- [Política de segurança](SECURITY.md)
- [Changelog](CHANGELOG.md)
- [Roadmap](docs/roadmap.md)
- [Decisões arquiteturais](docs/adr/0001-architecture.md)

## CI/CD
O workflow executa `mvn clean verify`, valida o contrato OpenAPI, testa os módulos JavaScript e a instalação Docker Compose com Playwright. Também executa benchmark de referência e restauração em outro projeto, gera SBOM CycloneDX e, para tags estáveis verificadas na main, publica a imagem Docker testada no GHCR e cria uma Release. Consulte [Actions](https://github.com/Jamersom-silva/StockFlow/actions) para resultados de cada execução.

## Contribuições
Discussões e propostas podem ser registradas em issues. Alterações devem incluir testes quando aplicáveis e documentação atualizada.

## Licença
[MIT](LICENSE) — Jamersom Silva.
