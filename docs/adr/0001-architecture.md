# ADR 0001 — Arquitetura inicial

Status: proposta para revisão. Data: 2026-12-22.

## Contexto
Evolução conceitual de projeto acadêmico para API genérica de comércio, sem infraestrutura do autor.

## Decisões
- Monólito modular com portas e adaptadores: menos custo operacional que microsserviços; exige disciplina de fronteiras.
- Self-hosted com Docker Compose: autonomia do instalador; operação e backups sob sua gestão.
- PostgreSQL compartilhado com tenant_id: simplicidade; isolamento exige restrições e testes rigorosos.
- Lotes e validade opcionais; conferência manual separada de saldo contábil: atende comércio sem PDV e evita falsa precisão.
- Scheduler e alertas persistentes consultáveis: sem broker obrigatório; SSE opcional após validação.
- Fotos em volume persistente com metadados no banco: sem serviço externo; backup coordenado obrigatório.
- PDF gerado localmente: sem API paga; limites de recursos necessários.
- JWT para pessoas e API keys para sistemas externos: credenciais administradas pelo instalador.

## Alternativas
Microsserviços, banco por empresa, armazenamento remoto obrigatório e SaaS central foram adiados por complexidade. Revisar decisões com métricas e necessidades reais.
