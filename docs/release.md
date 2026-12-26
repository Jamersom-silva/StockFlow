# Política de release

StockFlow segue versionamento semântico. `/api/v1` é a versão do contrato REST; alterações incompatíveis exigem estratégia de migração e revisão do contrato. Maven, configuração de runtime, contrato OpenAPI e etiqueta do container devem coincidir.

## Preparação da v1.0.0

1. Revisar o PR de qualidade/release e aguardar todos os checks, inclusive testes PostgreSQL, navegador, backup/restore e benchmark.
2. Incorporar o PR à `main`, aguardar o CI do commit incorporado e verificar os resultados.
3. Somente então criar a tag anotada na main verificada (mantenedor com permissão):
   ```bash
   git switch main
   git pull --ff-only
   python3 scripts/release_version.py --tag v1.0.0
   git tag -a v1.0.0 -m "StockFlow v1.0.0"
   git push origin v1.0.0
   ```
4. O workflow verifica a tag e ancestralidade na main, executa novamente todo o CI, salva a imagem Docker exata que passou no smoke, publica em GHCR com etiqueta de versão e cria o GitHub Release contendo o digest. PRs nunca publicam imagem. Não mova uma tag estável.
5. Confira o [GitHub Actions](https://github.com/Jamersom-silva/StockFlow/actions) e o [GitHub Releases](https://github.com/Jamersom-silva/StockFlow/releases). Na primeira publicação, o mantenedor deve conferir a visibilidade do pacote GHCR: por padrão um pacote novo pode ser **privado**, mesmo ligado a um repositório público. Ajuste para público se desejar permitir instalação sem token; confirme o pull sem login. A publicação depende das permissões do repositório/pacotes e da disponibilidade do registry. Não declare a imagem disponível antes disso.

O pipeline usa GITHUB_TOKEN com escopo mínimo por job (leitura no CI, packages:write na publicação e contents:write somente no release), seguindo https://docs.github.com/en/actions/tutorials/publish-packages/publish-docker-images. O artefato Docker tem retenção curta; o SBOM CycloneDX e os resultados de testes ficam no relatório de CI. A imagem v1 inicial é Linux amd64; outras arquiteturas podem compilar o fonte com Docker e Java 21.

## Instalação da imagem (quando publicada)

Na raiz do clone na tag correspondente, configure as três senhas em .env e escolha `STOCKFLOW_IMAGE=ghcr.io/jamersom-silva/stockflow:1.0.0`. Sempre que possível use o digest do Release, por exemplo `ghcr.io/jamersom-silva/stockflow@sha256:...` (substitua pelo digest real). Então:

```bash
docker compose pull db api
docker compose up -d --no-build
curl http://localhost:8080/actuator/health
```

Se o pacote ainda não estiver publicado ou acessível, use `docker compose up --build -d` com o fonte da tag. O software independe da disponibilidade do GHCR em runtime.

## Limites e segurança contínua

Os testes automatizados, a revisão de código, o SBOM, a política de atualização de dependências e o ensaio de recuperação são evidências de engenharia, não certificação de segurança nem pentest independente. Revise alertas de CVE e PRs do Dependabot antes de cada atualização, faça scan do container/SBOM no ambiente de publicação e mantenha o Java e PostgreSQL com correções. A v1 é direcionada a instalações de pequena escala, com uma instância, sem HA/failover automático, autenticação OIDC externa, push de fundo, RLS ou quotas distribuídas. O isolamento é implementado por autorização e constraints/queries por tenant, não por RLS. Consulte [operações](operations.md) e [segurança](security-design.md).
