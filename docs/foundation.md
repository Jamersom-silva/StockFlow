# StockFlow — Fundação local (etapa 04)

## Decisões
- JDK 21, Maven 3.9.x, Spring Boot 4.1.4 e springdoc-openapi 3.2.1, versões compatíveis.
- PostgreSQL 16 usa Flyway para schema. Hibernate valida, não cria ou atualiza tabelas.
- Execução self-hosted com dois serviços: API e banco, nenhuma infraestrutura do autor.
- Spring Security bloqueia todas as rotas de negócio. Somente GET /actuator/health e, se habilitada, documentação local. O usuário padrão do Spring não é criado. JWT, RBAC e API keys pertencem às etapas de identidade/integração.

## Fluxo da inicialização

```mermaid
flowchart TD
  C[Docker Compose] --> DB[PostgreSQL 16]
  DB --> B[Bootstrap: schema e papeis]
  B --> F[Flyway: migration V1]
  F --> A[Spring Boot: Hibernate valida]
  A --> H[Actuator health]
```

O papel bootstrap cria banco e papéis; a migration V1 revoga direitos sobre as tabelas de histórico. O migrator é dono do schema stockflow; o usuário stockflow_app tem USAGE e DML nas futuras tabelas de negócio, não DDL. Nas próximas migrations, restrições adicionais como auditoria append-only serão explícitas. O isolamento lógico entre empresas ainda não foi implementado.

## Inicialização

1. Copiar .env.example para .env e preencher as três senhas com valores diferentes e fortes.
2. Executar `docker compose up --build -d`.
3. Consultar `docker compose logs -f api` e `http://localhost:8080/actuator/health`. Em PowerShell usar `Invoke-RestMethod http://localhost:8080/actuator/health`.
4. Para habilitar documentação local, definir STOCKFLOW_DOCS_ENABLED=true e recriar API. A documentação runtime não corresponde ao contrato completo planejado em docs/openapi.json.
5. `docker compose down` para parar; não remover o volume de PostgreSQL em uso.

O script docker/postgres/init.sh é executado somente no primeiro boot do volume. Alterar .env posteriormente não troca a senha do papel existente: a alteração exige rotação administrada no banco e na configuração de forma coordenada. As variáveis não substituem uma solução de gestão de segredos de produção. O bootstrap local é de desenvolvimento; para produção, segredos protegidos, TLS via proxy, backup/restore e endurecimento adicional serão documentados antes da v1.

O Compose não publica o banco em portas externas, e limita a API a localhost. O Dockerfile usa etapas distintas de compilação e execução com usuário não-root. A imagem final ainda não é distribuída no GHCR.

## Como testar

- `mvn test`: testes isolados de configuração e autorização HTTP.
- `mvn verify`: executa os testes isolados e os de integração com PostgreSQL 16 em Testcontainers. Requer Docker ativo e acesso ao registry. Falha se Docker estiver indisponível; não ignora os testes silenciosamente.
- GitHub Actions executa lint OpenAPI, Maven verify, smoke test de Docker Compose e upload de relatórios.
- Testes de integração validam migration V1, usuário operacional, impossibilidade de criar objetos no schema e ler histórico, health mínimo e bloqueio de rotas.

## Evidências de validação local
- Linter OpenAPI 3.1: aprovado (arquivo versionado de 58 operações).
- JDK 21 e Maven 3.9.11: `mvn clean test` aprovado, 3 testes, zero falhas; `mvn -DskipTests package` gerou o JAR após os testes.
- PostgreSQL 16.16 nativo, com bootstrap SQL equivalente ao do Compose: migration V1 executada, Actuator UP, Swagger opt-in funcionou, rota de produto retornou 403, papel operacional sem CREATE no schema ou SELECT no histórico Flyway.
- Docker/Testcontainers não disponível no executor local; o caminho Docker e os testes `*IT` devem ser confirmados pelo CI antes da conclusão da etapa.

## Próxima etapa

Criar domínio de empresas/usuários, memberships, auditoria, migrations V2, JWT, RBAC e testes de isolamento multiempresa. Nenhum dado de demonstração ou cadastro padrão entra na fundação.

Referências: [Spring Boot](https://docs.spring.io/spring-boot/4.1/), [springdoc](https://springdoc.org/), [Testcontainers PostgreSQL](https://java.testcontainers.org/modules/databases/postgres/).
