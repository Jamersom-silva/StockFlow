# Política de segurança

A versão estável atual, após publicada, é o alvo de correções. Não publique tokens, dados reais, fotos de clientes, dumps ou chaves em issues.

Para relatar uma vulnerabilidade, use o recurso de relatório privado da aba Security do GitHub **se habilitado**. Caso contrário, solicite um canal privado ao mantenedor em uma issue sem detalhes técnicos ou dados sensíveis. Descreva a versão afetada, impacto, passos mínimos com dados sintéticos e condições de reprodução. Não teste instalações alheias sem autorização.

A API é multiempresa, mas cada instalação é administrada por seu operador. Mantenha HTTPS, segredos, backups cifrados, controles de rede, patches e monitoramento. O código utiliza defesa em profundidade; não implica certificação, auditoria independente ou promessa de ausência de vulnerabilidades. Consulte [modelo de ameaças](docs/security-design.md), [operações](docs/operations.md) e [release](docs/release.md).
