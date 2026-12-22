# StockFlow — Catálogo de produtos

O catálogo atende qualquer segmento comercial. A gestão de quantidade e a de validade são independentes: um produto sem lote pode ter estoque, e um produto com vencimento pode ser acompanhado por conferência manual sem saldo gerenciado.

## Autorização e rotas

Após provisionar empresa e login ([identidade](identity.md)), use `Authorization: Bearer <accessToken>` em todas as operações. OWNER e MANAGER escrevem; OPERATOR e VIEWER consultam. As rotas ficam sob `/api/v1`.

| Método e caminho | Operação |
|---|---|
| GET/POST /categories | Listar/criar categoria |
| PATCH /categories/{id} | Editar ou arquivar |
| GET/POST /suppliers | Listar/criar fornecedor |
| PATCH /suppliers/{id} | Editar ou arquivar |
| GET/POST /products | Pesquisar/criar produto com variante inicial |
| GET/PATCH /products/{id} | Detalhar/editar/arquivar |
| GET/POST /products/{id}/variants | Listar/adicionar variante |
| GET/PATCH /variants/{id} | Detalhar/editar/arquivar variante |
| PUT/GET/DELETE /products/{id}/image | Enviar, baixar ou remover foto |

### Exemplo: cadastrar tecido por metro

POST /api/v1/products (JSON):

```json
{
  "name": "Tecido de algodão",
  "description": "Vendido por metro",
  "stockManaged": true,
  "trackingMode": "NONE",
  "initialVariant": {
    "sku": "TEC-AZUL-01",
    "barcode": "0001234567890",
    "baseUnit": "m",
    "fractionalAllowed": true,
    "attributes": {"cor": "azul", "material": "algodão"}
  }
}
```

Vestuário pode ter variantes de tamanho e cor; bebidas por unidade usam baseUnit "un" e fractionalAllowed false. Para acompanhar a validade sem controlar saldo, escolha trackingMode EXPIRY e stockManaged false. NONE, LOT e EXPIRY são os únicos modos. Lotes, movimentos, quantidades e estoque mínimo serão implementados nas próximas etapas.

### Busca e regras

- GET /products?q=algodao&size=20&page=0; q procura texto literal em nome, descrição, SKU e barcode (sem remoção de acentos); sku é exato sem diferenciar maiúsculas; barcode é exato e pode retornar vários candidatos. SKU e barcode juntos precisam corresponder à mesma variante.
- SKU e nome de categoria únicos por empresa, desconsiderando maiúsculas e espaços nas extremidades; SKU arquivado continua reservado. Fornecedores podem ter nomes iguais.
- Produto nasce com variante inicial na mesma transação. Produto ativo precisa de pelo menos uma variante ativa. Produto arquivado torna suas variantes operacionalmente indisponíveis, mantendo os próprios estados para eventual reativação.
- Limite inicial de 50 variantes por produto, incluindo arquivadas, e 20 atributos por variante com chave até 80 e valor até 128 caracteres. Listagens paginadas (até 100 por página), incluindo arquivados e campo active.
- PATCH preserva campos ausentes; null em description, categoryId, barcode ou contact remove o valor; demais campos rejeitam null. Não é possível arquivar categoria usada por produto ativo.
- Unidade base é um rótulo configurável de até 24 caracteres e fractionalAllowed informa se quantidades fracionárias serão aceitas. A validação de quantidade e a imutabilidade de unidade, rastreio e arquivamento em presença de histórico/saldo deverão ser adicionadas na etapa de estoque, antes de abrir movimentações.
- Não existe quantidade contábil no catálogo; qualquer saldo será alterado somente por movimentos.

### Fotografias

Use PUT /products/{id}/image com multipart/form-data e parte file. Nome original não é utilizado; aceita somente JPEG/PNG detectado por conteúdo. Limites: 5 MiB por arquivo, 6 MiB por requisição multipart, 16 megapixels; fotos são subamostradas a até 2048 pixels no maior lado, reencodadas sem os metadados originais (orientação EXIF não é aplicada). Se o resultado ainda ultrapassar 5 MiB, será rejeitado. Uma operação de upload concorrente por instância; o cliente pode tentar novamente após 429.

GET devolve os pixels com Content-Type real e cache privado/no-store. DELETE remove a referência (idempotente). A substituição protege o arquivo anterior até commit. O arquivo é privado no volume Docker `product-images`, separado por UUID de empresa e nome gerado. Em execução nativa configure `STOCKFLOW_IMAGE_DIRECTORY` (default secrets/images); em Linux o diretório deve ter acesso exclusivo ao usuário da aplicação (700). Não expor os arquivos por servidor estático.

A referência, tamanho e SHA-256 são armazenados no PostgreSQL; arquivos são publicados por rename atômico no mesmo volume, antes de confirmar a transação. Rollback conhecido remove nova foto; commit remove a antiga. Falha abrupta pode deixar órfãos, ou backup inconsistente pode perder um arquivo referenciado. Preserve banco, chaves e volume de fotos juntos com a aplicação parada; reconciliação automatizada, quota de armazenamento, restauração validada e revisão de segurança permanecem pendências da v1.0. Não executar limpeza de órfãos com aplicação gravando.

A API não possui frontend nem promete notificação sonora nesta fase. A interface futura utilizará as rotas de catálogo para captura de fotos e conferência de produtos.

Referências técnicas: [OWASP File Upload](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html), [Java 21 ImageReader](https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/javax/imageio/ImageReader.html), [PostgreSQL constraints](https://www.postgresql.org/docs/16/ddl-constraints.html).
