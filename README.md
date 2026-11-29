# TV Box Launcher (Galaxy Note 20 → TV via HDMI)

Launcher em Kotlin que transforma o Note 20 (One UI / Android 13) num TV Box:
grade de apps navegável por controle remoto/D-Pad, Modo TV 1080p sem barras pretas,
e um painel web na porta 8080 para ver e controlar a tela pelo navegador de outro celular.

## Baixar o APK

Cada alteração na branch `main` gera uma **Release** com o APK pronto:

**https://github.com/Emmanuel-Melo/N20launcher/releases/latest** → baixe `N20launcher.apk`.

Não precisa de login no GitHub. O número da versão (1.0.N) sobe a cada compilação.

## Compilar na nuvem (GitHub Actions)

O workflow `.github/workflows/android.yml` roda a cada push (ou em **Actions → Build APK → Run workflow**)
com JDK 17 e Gradle 8.7, publica os APKs como artefato e, na `main`, cria a Release.

Versões: Gradle 8.7 · AGP 8.5.2 · Kotlin 1.9.24 · compileSdk/targetSdk 34 · minSdk 26.

### Assinatura fixa (para atualizar sem desinstalar)

Sem configuração, cada compilação é assinada com uma chave de debug nova, e o Android
exige desinstalar a versão anterior antes de instalar a nova. Para atualizar por cima,
cadastre em **Settings → Secrets and variables → Actions** os secrets
`SIGNING_KEYSTORE_BASE64` (arquivo .jks em base64), `SIGNING_STORE_PASSWORD`,
`SIGNING_KEY_ALIAS` e `SIGNING_KEY_PASSWORD`.

## Configuração no Note 20 (uma vez)

1. **Instale o APK** e defina como tela inicial:
   Configurações → Apps → Escolher apps padrão → App da tela inicial → *TV Box Launcher*.
2. **Acessibilidade** (necessária para toques, Voltar/Home/Recentes, digitação e bloqueio):
   botão *Ativar Serviço de Acessibilidade* → Apps instalados → *TV Box – Controle Remoto*.
   No Android 13, apps instalados fora da loja ficam com "Configuração restrita": abra
   *Info do App* → menu ⋮ → **Permitir configurações restritas** e tente de novo.
3. **Modo TV (1080p)** precisa da permissão `WRITE_SECURE_SETTINGS`, concedida pelo PC
   (Depuração USB ativa nas Opções do desenvolvedor):
   ```
   adb shell pm grant com.tvbox.launcher android.permission.WRITE_SECURE_SETTINGS
   ```
   Equivalente manual: `adb shell wm size 1080x1920` e `adb shell wm density 213`
   (restaurar: `adb shell wm size reset` e `adb shell wm density reset`).
4. **Brilho mínimo AMOLED**: botão *Permitir Ajuste de Brilho* → ativar "Modificar configurações do sistema".
5. **Bateria**: botão *Liberar Otimização de Bateria* → *Remover otimização* e depois
   *Suspensão profunda (Samsung)* → Limites de uso em segundo plano → tirar o app de
   "Apps em suspensão profunda" e colocar em "Apps que nunca entram em suspensão".

## Tela inicial (estilo Apple TV)

- **Top Shelf** (≈35% da altura): relógio grande, data, pílula com o endereço do controle
  remoto (`http://IP:8080`, ponto verde quando o servidor está ativo) e botões translúcidos:
  Modo TV 1080p, Restaurar tela, Acessibilidade, Espelhamento, Bateria, **Descanso** (lua),
  Brilho e Ajustes.
- **Cartões**: cantos de 20dp; em foco crescem 1,12x em 150 ms, ganham sombra e borda branca,
  e o nome do app aparece abaixo. Apps com banner de TV mostram o banner no cartão.

### Escolher os apps da Home

- O último cartão da grade é **+ Adicionar App**. Ele abre uma lista com todos os apps que
  podem ser abertos no aparelho, com pesquisa e caixas de seleção (OK marca/desmarca).
  Salvar mantém a ordem atual e acrescenta os novos no fim.
- **Segurar OK** (ou toque longo / tecla MENU) num cartão abre: *Remover da tela inicial*
  (o app continua instalado), *Mover para a esquerda/direita/início* e *Info do app*.
- A lista fica salva no aparelho (SharedPreferences).

### Protetor de tela anti-burn-in

- Depois de **5 minutos** sem interação na tela inicial (toque, tecla ou comando do painel web),
  a tela fica preta com um relógio cinza que muda de lugar a cada 30 s.
- O brilho vai a zero enquanto o protetor está ativo (e volta ao sair); com a permissão de
  Brilho concedida, o brilho do sistema também é reduzido.
- Qualquer toque, tecla ou comando do controle remoto web fecha o protetor. A primeira tecla
  só acorda a tela, sem abrir nada. O botão **Descanso** ativa o protetor na hora.
- O keep-alive automático do painel web não conta como atividade.

## Uso

- Na TV aparecem o endereço (ex.: `http://192.168.1.50:8080`) e o status no topo.
- **Iniciar Espelhamento Web** pede a autorização de captura de tela do Android e sobe o servidor.
- No outro celular, conectado ao mesmo Wi-Fi, abra o endereço no navegador:
  - toque = clique, arrastar = deslizar, segurar = toque longo (coordenadas proporcionais à tela real);
  - Voltar, Home, Recentes, Teclado (digita no campo focado do Note 20), Notificações;
  - Volume +/−, Mudo, Brilho mín./normal, Bloquear tela, Modo TV / Tela original;
  - qualidade, FPS e resolução do stream ajustáveis.
- Se o cabo HDMI for desconectado com o Modo TV ativo, a resolução original é restaurada sozinha
  (quando o adaptador informa o estado HDMI ao sistema). O botão *Restaurar Tela Original* faz isso manualmente.

## Observações

- Se o Samsung DeX abrir ao conectar o HDMI, troque para **espelhamento de tela** pela notificação do DeX.
- Bloquear a tela (painel web) desliga também a imagem na TV, pois o HDMI espelha o painel.
- O painel web não tem senha: use apenas em redes Wi-Fi confiáveis.
- O Android pede a autorização de captura a cada vez que o espelhamento é iniciado.

## Estrutura

```
settings.gradle.kts · build.gradle.kts · gradle.properties
gradle/wrapper/gradle-wrapper.properties
.github/workflows/android.yml
app/build.gradle.kts · app/proguard-rules.pro
app/src/main/AndroidManifest.xml
app/src/main/assets/web/index.html            painel web (HTML/CSS/JS)
app/src/main/java/com/tvbox/launcher/
  MainActivity.kt                    launcher HOME, grade D-Pad, cabeçalho, botões
  AppListAdapter.kt                  cartões estilo tvOS + cartão "+ Adicionar App"
  AppPickerDialog.kt                 seletor de apps com pesquisa e caixas de seleção
  AppRepository.kt                   lista de apps com getLaunchIntentForPackage
  HomeAppsStore.kt                   pacotes escolhidos para a Home (SharedPreferences)
  ScreenSaverController.kt           protetor de tela anti-burn-in (5 min)
  RemoteActivityBus.kt               comandos do WebSocket reiniciam o protetor
  MirrorService.kt                   ForegroundService (mediaProjection) + servidor
  ScreenCapturer.kt                  MediaProjection → VirtualDisplay → JPEG
  MirrorWebServer.kt                 NanoHTTPD + WebSocket (porta 8080)
  CommandHandler.kt                  comandos JSON → ações no aparelho
  RemoteControlAccessibilityService.kt  dispatchGesture / performGlobalAction / texto
  DisplayModeManager.kt              wm size/density via IWindowManager, shell ou Settings
  BrightnessController.kt            brilho 0 / restauração
  BatteryHelper.kt                   otimização de bateria + Device Care Samsung
  HdmiMonitor.kt                     restauração automática ao desconectar HDMI
  NetworkUtils.kt · ScreenInfo.kt · Prefs.kt · TvLauncherApp.kt
app/src/main/res/...                 layouts, drawables, ícone adaptativo, strings, tema
```
