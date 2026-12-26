# StockFlow — Identidade e operação local

A instalação é independente do autor. Não existe cadastro público de empresas nem senha padrão. Um administrador da infraestrutura provisiona cada empresa localmente, depois o OWNER gerencia seus membros.

## Provisionamento inicial

Inicie o Compose seguindo o README. Após o health indicar UP, execute (Bash, a partir da raiz):

```bash
export STOCKFLOW_BOOTSTRAP_COMPANY_ID="$(cat /proc/sys/kernel/random/uuid)"
export STOCKFLOW_BOOTSTRAP_COMPANY_NAME="Minha Loja"
export STOCKFLOW_BOOTSTRAP_OWNER_EMAIL="owner@example.com"
export STOCKFLOW_BOOTSTRAP_TIME_ZONE="America/Recife"
# Leia a senha sem imprimir no terminal (mínimo de 12 caracteres para conta nova).
read -rsp "Senha do OWNER: " STOCKFLOW_BOOTSTRAP_OWNER_PASSWORD; echo
export STOCKFLOW_BOOTSTRAP_OWNER_PASSWORD
docker compose run --rm \
  -e STOCKFLOW_BOOTSTRAP_COMPANY_ID -e STOCKFLOW_BOOTSTRAP_COMPANY_NAME \
  -e STOCKFLOW_BOOTSTRAP_OWNER_EMAIL -e STOCKFLOW_BOOTSTRAP_TIME_ZONE \
  -e STOCKFLOW_BOOTSTRAP_OWNER_PASSWORD api \
  --spring.main.web-application-type=none --stockflow.bootstrap.enabled=true
unset STOCKFLOW_BOOTSTRAP_OWNER_PASSWORD
```

No Windows PowerShell, use `$env:STOCKFLOW_BOOTSTRAP_COMPANY_ID = [guid]::NewGuid().ToString()`, defina as demais variáveis com `$env:NOME = "valor"`, utilize `Read-Host -MaskInput` (PowerShell 7) para a senha e execute o mesmo comando Docker em uma linha. Remova a variável com `Remove-Item Env:STOCKFLOW_BOOTSTRAP_OWNER_PASSWORD`. Guarde o UUID exibido para login. Variáveis de ambiente de processo podem ser inspecionadas por administradores do host/Docker; restrinja esse acesso.

A chave RSA PKCS#8 (DER) é criada no volume privado `jwt-keys` quando `STOCKFLOW_JWT_INITIALIZE=true`, ou fornecida previamente pelo instalador. Preserve esse volume junto ao backup do banco; não publique a chave. Em desenvolvimento nativo, defina `STOCKFLOW_JWT_KEY_FILE` e autorize a inicialização somente na primeira execução. Nunca apague os volumes inadvertidamente.

## Operações implementadas

Base URL: `http://localhost:8080/api/v1` (HTTPS obrigatório fora do ambiente local). Swagger é opt-in e permite consultar os controllers; submissão pelo Swagger desabilitada. O contrato completo planejado está em `docs/openapi.json`.

| Método e rota | Acesso |
|---|---|
| POST /auth/login | E-mail, senha e companyId |
| POST /auth/refresh | Refresh token válido |
| POST /auth/logout | Revoga família de refresh |
| POST /auth/invitations/accept | Convite de uso único e senha |
| GET /me; GET /company | Membro ativo |
| PATCH /company | OWNER |
| GET /memberships; POST /memberships | OWNER |
| PATCH /memberships/{userId} | OWNER |
| GET /audit-events | OWNER ou MANAGER |

Login retorna accessToken (15 min), refreshToken, tokenType e expiresIn. Envie `Authorization: Bearer <accessToken>` às rotas autenticadas. Refresh rotaciona o token; substitua ambos na resposta e nunca faça refresh concorrente. Reuso de refresh rotacionado invalida a família; prazo absoluto de sete dias. Logout não invalida imediatamente o access token, mas desativação de membro o invalida inclusive após reativação.

OWNER emite convite, válido por 24 horas; o segredo aparece uma única vez. Entregue-o em canal seguro. Conta existente comprova sua senha atual. O último OWNER ativo não pode ser removido, desativado ou rebaixado. Usuários podem participar de mais de uma empresa, mas cada login seleciona uma única empresa.

## Limites e responsabilidades

- Senhas Argon2id; JWT RS256 validado com emissor, audiência, prazo, claims obrigatórios e associação vigente no banco.
- O papel vem do banco, nunca do corpo. Tenant vem de identidade autenticada; consultas e chaves compostas restringem referências. RLS ainda não implementada.
- Limite inicial de 16 KiB para corpos das operações de identidade; quotas de autenticação por IP/conta em memória (instância única). O proxy deve limitar/temporizar requisições, proteger TLS e manter Swagger privado.
- Auditoria é append-only para papel operacional; banco não recebe refresh/invite em claro.
- API Keys de integração foram implementadas na V6; consulte [integrações](integrations.md). A [interface opcional](ui.md) usa refresh em cookie HttpOnly e JWT em memória. Recuperação de senha, rotação RSA com janela de convivência e retenção automatizada de sessões/auditoria continuam futuras evoluções.
