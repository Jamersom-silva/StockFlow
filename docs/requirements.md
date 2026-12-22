# Requisitos v0.1

## Objetivo
API REST MIT, self-hosted, multiempresa, para comércio geral. Não exige PDV nem infraestrutura do autor. Interface de referência futura para uso manual.

| ID | Requisito | Aceitação |
|---|---|---|
| RF01 | Empresas, usuários e papéis | Usuário só acessa empresas autorizadas |
| RF02 | Catálogo, categorias, fornecedores, SKU, código de barras, variantes e unidades | Cadastro e consulta paginada; nome obrigatório; SKU único por empresa |
| RF03 | Foto opcional | Upload autorizado, validação de imagem e recuperação após reinício |
| RF04 | Locais e estoque manual | Entrada, saída, ajuste e transferência com histórico |
| RF05 | Lotes e validade opcionais por produto | Conferência registra lote, quantidade, operador e data |
| RF06 | Alertas de validade e estoque mínimo | Geração automática, reconhecimento e resolução distintos |
| RF07 | Relatórios PDF e CSV | Filtros por período, categoria e local; dados isolados por empresa |
| RF08 | Integrações opcionais | API keys revogáveis, escopos, idempotência e reversão |
| RF09 | Auditoria | Identificar ator, operação e instante |
| RF10 | Documentação OpenAPI | Contratos e erros documentados |

## Não funcionais
- Java 21, Spring Boot, PostgreSQL, Flyway, Maven, Docker Compose.
- JWT para usuários, chaves de integração armazenadas como hashes, RBAC, HTTPS em produção, segredos externos ao código.
- Transações atômicas, isolamento multiempresa e testes de concorrência.
- Logs sem credenciais, Actuator restrito, backups de banco e imagens documentados.
- Testes JUnit, Mockito e Testcontainers; CI Maven verify.
- Sem serviços pagos obrigatórios; metas quantitativas de desempenho serão definidas após benchmark.

## Escopo
MVP: identidade, catálogo, fotos, estoque manual, lotes, conferências, alertas consultáveis e PDF. CSV e integração genérica entram na evolução da v1; interface responsiva de referência necessária para câmera e som, mas separada da API. Fora do escopo: caixa fiscal, pagamentos, SaaS hospedado pelo autor e adaptadores proprietários específicos.
