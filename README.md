# RadarColetor

Protótipo Android nativo em Kotlin para testar captura de tela consentida e classificação experimental da plataforma exibida.

## Versão atual: 0.3.0

- Aplicativo Android com controles para iniciar e encerrar a coleta.
- Captura somente após autorização explícita do Android (MediaProjection).
- Notificação persistente durante a sessão de captura.
- OCR processado temporariamente em memória para reconhecer, de forma experimental, Uber ou 99.
- Seleção persistente de Uber, 99 ou ambos para uma mesma sessão de monitoramento.\n- Registro local privado de início/fim, plataformas selecionadas e mudanças de categoria reconhecida com horário.\n- Exportação do histórico JSONL pelo seletor de documentos do Android; a cópia não apaga nem altera o arquivo original.
- Nenhuma imagem, texto OCR bruto, coordenada GPS, endereço, valor de corrida, ganho, saldo, dívida, mensagem ou dado de passageiro é gravado ou transmitido.

## Privacidade e limites

A captura de tela é uma permissão ampla: durante uma sessão ativa, o Android pode fornecer imagens de qualquer aplicativo exibido. Use apenas em sessões próprias e autorizadas, mantenha telas pessoais fechadas e encerre a captura ao terminar.

A classificação pode errar e não mede demanda, preço, origem, destino, localização ou qualidade de corrida. Esta versão não possui mapas de calor, GPS, backend ou sincronização automática. A seleção de Uber + 99 significa monitorar as duas categorias ao longo da mesma sessão, conforme cada app aparece na tela; MediaProjection não captura duas telas independentes simultaneamente. É um protótipo técnico, não um produto pronto para distribuição.

## Compilar

O workflow GitHub Actions em `.github/workflows/android.yml` compila o APK de depuração usando JDK 17 e Gradle 8.11.1 em cada push para `main`, ou manualmente pela aba Actions.

Quando o workflow terminar com sucesso, baixe o artefato `RadarColetor-debug-apk`, que contém `app-debug.apk`.

## Próximas etapas

1. Confirmar build e instalação em aparelho Android real.
2. Testar autorização, início, encerramento e liberação dos recursos de captura.
3. Melhorar a classificação e criar testes para falsos positivos.
4. Projetar agregação por região aproximada sem guardar coordenadas precisas.
5. Implementar mapas de calor somente com dados agregados e sem conteúdo pessoal.
6. Antes de qualquer piloto com terceiros, preparar consentimento, política de privacidade, retenção e exclusão e avaliar LGPD e termos das plataformas.

## Segurança

Não use dados reais de passageiros ou informações financeiras em testes. Não inclua credenciais, tokens ou dados pessoais em issues ou commits.
