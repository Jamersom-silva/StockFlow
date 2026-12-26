# Operação self-hosted e recuperação

O StockFlow v1 tem um único processo Spring Boot por instalação, banco PostgreSQL 16 e volumes privados. Não é um SaaS e não exige conta em infraestrutura do autor. O mantenedor da instalação decide sobre hospedagem, HTTPS, acesso, retenção, backup e recuperação.

## Instalação e exposição

- Docker Engine/Compose v2, Docker Desktop no Windows ou Linux; Python 3.11+ para as ferramentas de manutenção. Comece com a instalação do [README](../README.md), três senhas fortes e distintas e o [bootstrap local](identity.md).
- Preserve `postgres-data`, `jwt-keys` e `product-images`. Após a primeira geração da chave, defina `STOCKFLOW_JWT_INITIALIZE=false` e recrie a API. Perder o arquivo PKCS#8 invalida assinaturas e a derivação HMAC das API Keys; não gere uma chave nova silenciosamente.
- O Compose publica apenas 127.0.0.1, não o banco. Para o celular/Internet, termine TLS em proxy reverso configurado pelo operador; permita HTTPS, limite corpo/conexões/tempo, mantenha Swagger desativado e configure `STOCKFLOW_UI_ORIGIN` para a origem pública exata e cookie Secure. Não publique Docker socket, portas administrativas, backups ou diretórios de fotos.
- O proxy deve limitar tráfego por cliente com cabeçalhos de encaminhamento confiáveis. O StockFlow não acredita em X-Forwarded-For fornecido pelo cliente. O limite interno é por peer observado e por conta/chave, em memória; reinícios o reinicializam e réplicas não compartilham contadores.
- A imagem executa usuário sem root, sem capabilities adicionais e sem novos privilégios; o shutdown gracioso tem janela Compose de 45 segundos. Não execute múltiplas réplicas na v1 sem reavaliar scheduler, storage, quotas e locking.

## Operação e observabilidade

`docker compose ps`, `curl http://localhost:8080/actuator/health` e `docker compose logs --tail=100 api` são verificações básicas. O health é agregado. Logs de operações lentas (>= 1 s), 429 e 5xx trazem requestId, rota modelo, status e duração sem query string, token ou payload. Configure rotação/coleta de logs e alerta sobre falhas de health, espaço em disco, memória e backups no ambiente do operador. Use auditoria autenticada para investigar ações de negócio; não exponha Actuator administrativo.

## Backup coordenado (com janela de manutenção)

O backup contém **dados sensíveis**, hashes de senha, histórico de sessões, API Keys derivadas e chave privada. Guarde-o fora do Git, cifrado em armazenamento controlado, com cópia independente. O SHA-256 detecta corrupção acidental; não autentica um arquivo substituído junto com o manifesto. Não restaure backups não confiáveis. Não inclua o diretório de backup nos artefatos de CI. As credenciais do `.env` e a configuração do proxy precisam de cópia protegida separada.

Nos exemplos, `stockflow` é o nome do projeto Compose utilizado na instalação. Confira com `docker compose ls` e use sempre o nome exato. Comandos Bash/WSL2, a partir da raiz do repositório:

```bash
# Impede novas escritas; agende a indisponibilidade e pare outros escritores externos.
docker compose --project-name stockflow stop api
mkdir -p "$HOME/stockflow-backups"
chmod 700 "$HOME/stockflow-backups"

# O diretório de destino não pode existir.
BACKUP="$HOME/stockflow-backups/$(date +%Y%m%d-%H%M%S)"
python3 scripts/maintenance.py backup "$BACKUP" --project stockflow
python3 scripts/maintenance.py verify "$BACKUP"

# Só após verificar o backup, reabra a instalação original.
docker compose --project-name stockflow start api
```

São produzidos: dump lógico PostgreSQL custom-format com schema/ACLs/histórico Flyway, tar da chave, tar das fotos e manifesto JSON com versão do schema, data e SHA-256. O script exige que somente db esteja em execução; não apaga containers ou volumes. O dump não contém senhas dos papéis do cluster. O uso de `pg_dump` com `pg_restore --single-transaction` segue a documentação oficial PostgreSQL: https://www.postgresql.org/docs/16/app-pgrestore.html.

## Restauração em novo projeto

Nunca restaure sobre um banco existente. Use a mesma versão de código/imagem do backup e um nome de projeto distinto. Configure as três senhas da nova instalação via `.env` (papéis com os mesmos nomes). Não inicie a API antes da restauração.

```bash
# Projeto separado, porta de recuperação local e geração de chave desabilitada.
export STOCKFLOW_PORT=8081
export STOCKFLOW_JWT_INITIALIZE=false
docker compose --project-name stockflow-recovery up -d --wait db

# Se estiver usando o código local, prepare a imagem antes do restore.
docker compose --project-name stockflow-recovery build api
# Se estiver usando uma imagem publicada, faça docker compose pull api em vez do build.
python3 scripts/maintenance.py restore "$BACKUP" --project stockflow-recovery --confirm-empty

# Apenas após sucesso; ainda em localhost, sem liberar acesso externo.
docker compose --project-name stockflow-recovery up -d --no-build api
curl http://localhost:8081/actuator/health
```

A ferramenta recusa banco com objetos e volumes não vazios; verifica os checksums, caminhos e permissões do tar antes de escrever; restaura o banco em transação única e copia chave/fotos com o UID da aplicação. Não restaura automaticamente o proxy nem as senhas. Se qualquer etapa falhar, mantenha a API parada: descarte **somente o destino descartável comprovado**, depois tente outro projeto novo. Não use `down -v` na instalação original.

O backup repõe o ponto no tempo: contas, convites, sessões e chaves revogadas depois do snapshot podem voltar a existir. Em recuperação de desastre ou incidente, reconcilie permissões e eventos externos, revogue sessões/credenciais recuperadas conforme necessidade, troque senhas comprometidas e API Keys, e mantenha a instalação isolada até a revisão. JWTs emitidos antes da recuperação podem durar até 15 minutos. A troca da chave da instalação não é uma rotação transparente: exige reemissão de API Keys e revisão de sessões, conforme o guia de identidade.

Valide login, fotos, estoque, relatórios, auditoria, integrações e permissões antes de encaminhar tráfego para o destino. O smoke do CI restaura em projeto Compose diferente e prova JWT, foto byte a byte, saldo, API Key, replay idempotente e auditoria.

## Atualização, retenção e capacity planning

Faça backup e teste de restauração antes de atualizar. Use tag estável ou digest publicado; nunca faça downgrade de schema com Flyway. Teste a atualização em cópia isolada. A recuperação por snapshot perde operações após o ponto do backup; uma estratégia de log contínuo/PITR pode ser necessária para objetivos de recuperação menores. Defina periodicidade de backup e retenção conforme os riscos da empresa, e teste periodicamente a recuperação.

Não apague movimentos, auditorias, ledger de eventos, idempotência ou credenciais revogadas simplesmente para economizar espaço; isso pode romper invariantes e replay. Defina política documentada com a empresa, capacidade e requisitos de privacidade; limpeza de arquivos órfãos exige comparar referências do banco com a árvore privada em janela de manutenção. A v1 não faz expurgo automático de dados de negócio.

O benchmark em `scripts/benchmark.py --confirm-disposable` deve rodar **somente em uma empresa de teste**, pois cadastra produtos e movimentos. O CI usa 30 produtos, 4 clientes, 40 escritas e 40 leituras por cenário, replay e exportação PDF. Publica p50/p95/max, vazão e erros em `target/benchmark.json`. Esses números são indicativos daquele ambiente, não SLA, teste de escala ou garantia para produção. Expanda o teste para o volume, concorrência, rede, hardware, fotos e lotes reais antes de operar em escala.
