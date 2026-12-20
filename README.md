# RadarColetor

Aplicativo Android nativo em Kotlin para desenvolver uma coleta responsável de sinais agregados de demanda de corridas.

## Objetivo

Construir uma ferramenta que ajude motoristas a observar tendências por região aproximada e faixa de horário, sem transformar dados pessoais ou financeiros em dados do Radar.

## Privacidade como requisito

O RadarColetor não deve coletar, armazenar ou transmitir:
- nomes, telefones ou identificadores de passageiros;
- endereços completos ou coordenadas precisas de embarque/desembarque;
- saldos, ganhos, faturamento, dívidas ou informações bancárias;
- credenciais, tokens ou dados de acesso às plataformas.

Qualquer captura de tela dependerá de autorização explícita do Android e de comando claro do motorista para iniciar e parar. O processamento deve ocorrer localmente, com minimização e descarte de conteúdo identificável antes de persistir sinais agregados.

## Estado desta versão

Este repositório está sendo inicializado. A captura, a extração de sinais e os mapas de calor ainda não estão implementados.

## Plano de desenvolvimento

1. Tela inicial com explicação de privacidade e controles de coleta.
2. Captura opcional via MediaProjection, com consentimento do Android.
3. Processamento local e descarte de conteúdo sensível.
4. Agregação por região aproximada e faixa de horário.
5. Visualização de tendências em mapas de calor.
6. Testes automatizados e validação de segurança antes de qualquer distribuição.

## Compilação

O projeto será configurado para Android, Kotlin e JDK 17. A compilação contínua será executada pelo GitHub Actions.

## Segurança

Não use dados reais de passageiros ou informações financeiras em testes. Reporte vulnerabilidades por canal privado, evitando publicar dados pessoais em issues.
