# Regras de negócio

- RN01: tenant derivado da identidade autenticada e associação autorizada; nunca confiar isoladamente em ID enviado pelo cliente.
- RN02: SKU único por empresa; variantes têm identidade própria; código de barras não identifica necessariamente lote.
- RN03: unidade base por variante, conversões explícitas e quantidades decimais exatas; unidade indivisível rejeita frações.
- RN04: saldo não negativo; entrada, saída, ajuste e transferência atômicos, com histórico imutável e reversões compensatórias.
- RN05: lote único por empresa e variante; validade não antecede fabricação; controle opcional por produto.
- RN06: FEFO para saídas elegíveis sem lote explícito, registrando alocação presumida; conferência física corrige divergências.
- RN07: lote vencido bloqueado para venda/consumo; descarte autorizado e auditado. Política inicial: vencido após a data de validade no fuso da empresa.
- RN08: conferência manual registra quantidade observada, local, operador e instante; observação não equivale automaticamente a saldo contábil. Ajuste exige autorização.
- RN09: alertas padrão 30, 15, 7 e 1 dia, configuráveis por empresa/produto; severidade mais alta aplicável; vencido é estado distinto.
- RN10: alertas persistentes e deduplicados por lote/local/tipo; reconhecimento não resolve; resolver após retirada ou confirmação de saldo zero; sinalizar conferência antiga.
- RN11: estoque mínimo configurável; reavaliar após movimentações.
- RN12: PDV envia venda confirmada, identificador externo e itens; repetição não duplica baixa; payload conflitante rejeitado; devolução/cancelamento por compensação. Falhas devem permitir reconciliação.
- RN13: foto opcional; validar conteúdo, tamanho e autorização; nome de arquivo gerado pelo servidor; não executar arquivos enviados.
- RN14: relatórios filtrados por tenant e permissão; indicar data de emissão, última conferência e distinguir saldo registrado de observado.
- RN15: chaves de API com escopos, expiração e revogação; exibir segredo apenas na criação.
- RN16: alerta sonoro depende da interface e permissões do navegador; API não promete entrega sonora com cliente fechado.

## Testes de aceitação essenciais
Duas empresas não compartilham registros nem imagens; duas saídas concorrentes não deixam saldo negativo; repetir venda não altera saldo duas vezes; lote vencido não sai para venda; reconhecer alerta mantém pendência; produto sem validade não gera alerta de vencimento.
