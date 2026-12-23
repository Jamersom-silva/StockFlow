# StockFlow — Relatórios PDF e CSV

O módulo de relatórios é somente de leitura, usa PostgreSQL e Apache PDFBox 3.0.8 (Apache License 2.0), e não depende de serviço externo. Não requer migration nova. Os arquivos são gerados sob demanda diretamente na instalação do cliente, sem link público nem persistência de cópias no servidor.

## Rotas e filtros

Todas exigem JWT da empresa e papel OWNER, MANAGER ou VIEWER. OPERATOR não exporta. Use `format=pdf` (padrão) ou `format=csv`; `locationId` e `categoryId` são opcionais. Identificadores de outra empresa retornam 404. O intervalo é inclusivo, no fuso civil da empresa, com até 366 dias.

| Rota em /api/v1/reports | Datas | Dados |
|---|---|---|
| /expirations | from, to obrigatórios | Evidência atual de lotes EXPIRY com validade no intervalo e saldo ou última observação positiva |
| /inventory | Não aceita datas | Posições de saldo contábil atuais (inclusive posições com zero) |
| /movements | from, to obrigatórios | Linhas de movimentos por instante de registro; transferência tem origem e destino distintos |
| /losses | from, to obrigatórios | Descartes explícitos e respectivas reversões, pelo instante de cada movimento |
| /inspections | from, to obrigatórios | Histórico de observações físicas por instante de conferência |

O relatório de validades calcula a urgência com a política efetiva e data local da emissão, mesmo antes do próximo ciclo do scheduler. Inclui lotes fora da faixa preventiva se estiverem no intervalo solicitado. Lote sem evidência, com ambas as quantidades zero, produto/variante/local arquivado, ou modo LOT/NONE não entra nesse relatório. Validades de observações manuais não inventam saldo contábil; divergências permanecem visíveis, e a última conferência antiga recebe a marca de desatualizada. Relatórios de estoque e validades são **correntes**, não reconstituições históricas.

## Exemplos

```bash
# Relatório mensal de validades, com foto quando disponível na instalação.
curl --fail --get "http://localhost:8080/api/v1/reports/expirations" \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  --data-urlencode "from=2027-01-01" --data-urlencode "to=2027-01-31" \
  --data-urlencode "format=pdf" -o validades-janeiro.pdf

# Exportar o estoque atual para análise em planilha.
curl --fail "http://localhost:8080/api/v1/reports/inventory?format=csv" \
  -H "Authorization: Bearer $ACCESS_TOKEN" -o estoque.csv
```

O PDF é paginado em A4 horizontal, com cabeçalho da empresa, filtros, emissão, informação sobre o conteúdo e rodapé numerado. Inclui thumbnail de foto no relatório de validade; ausente ou indisponível é identificado. A fonte incorporada é Liberation Sans do PDFBox, com substituição por '?' para glifos não disponíveis (o CSV mantém Unicode). Quantidade não informada/não aplicável aparece como traço; zero é exibido como zero. Histórico de movimentos e conferências usa nomes, categorias e locais do cadastro atual; identidade da variante e unidade ficam protegidas pelo histórico.

Perdas não equivalem a prejuízo monetário: o relatório registra quantidade descartada positiva e restituição por reversão de descarte negativa, no período da própria operação. Ajustes de baixa não são inferidos como perda. Não somar grandezas de unidades diferentes.

CSV é UTF-8 com BOM, vírgula, linhas CRLF e campos entre aspas. Textos que possam iniciar fórmula de planilha recebem apóstrofo de proteção; decimais gerados pelo servidor mantêm sinal e precisão. Para SKU/códigos longos e decimais de alta precisão, importe colunas como texto, evitando conversões automáticas da aplicação de planilha. CSV não inclui imagens.

## Limites e proteção

- Até 1000 linhas, 100 fotos distintas em PDF de validades e 24 MiB de saída. Excesso retorna 422, sem omitir linhas silenciosamente. Reduza filtros.
- Uma exportação simultânea por instância, quota de 20 tentativas por usuário/empresa a cada janela de 5 minutos em memória (429); para múltiplas réplicas, quota compartilhada é futura.
- Consulta limitada a 15 s e transação a 28 s; orçamento cooperativo de geração de 30 s (503 quando excedido). Não há cancelamento rígido de I/O bloqueado; monitorar em produção.
- Captura sob trava compartilhada de tenant, inclusive leitura das fotos privadas locais por referência validada/checksum. A geração do PDF ocorre após liberar a transação. Nada busca URLs fornecidas pelo cliente.
- Content-Disposition attachment, nome gerado, Cache-Control no-store, X-Content-Type-Options nosniff; arquivo não é armazenado no serviço. Relatório vazio é PDF válido ou CSV com cabeçalho somente.

Antes da v1.0: benchmark com 1000 linhas, 100 fotos e tenants concorrentes, análise de dependências e observabilidade; opções assíncronas para relatórios maiores permanecem futuras.
