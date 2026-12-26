# StockFlow v1.0.0

Primeira versão estável planejada do projeto open-source, evolução conceitual do projeto acadêmico de controle de estoque.

- API REST /api/v1 self-hosted com Java 21, Spring Boot, PostgreSQL, Flyway, Swagger opt-in e Docker Compose.
- Identidade multiempresa, JWT RS256, refresh rotativo, RBAC, convites, auditoria e API Keys com escopos.
- Catálogo, unidades, variantes, fotos privadas, lotes, validades, movimentos e conferências manuais independentes do PDV.
- FEFO, alertas por severidade, notificação sonora na interface, exportações PDF/CSV, integração atômica de vendas/devoluções e idempotência.
- Interface web responsiva em português, opcional e sem dependência de serviço externo.
- Limites operacionais, backup coordenado, restauração isolada, benchmark de referência, SBOM e CI/CD de imagem versionada.

Consulte docs/operations.md, docs/release.md e docs/ui.md. A versão não inclui hospedagem pelo autor, push em segundo plano ou garantia de segurança/capacidade específica. Use HTTPS e revise o ambiente antes de expor a API.
