# TV Box Launcher (Galaxy Note 20 → TV via HDMI)

Launcher em Kotlin que transforma o Note 20 (One UI / Android 13) num TV Box:
grade de apps navegável por controle remoto/D-Pad, Modo TV 1080p sem barras pretas,
e um painel web na porta 8080 para ver e controlar a tela pelo navegador de outro celular.

## Compilar na nuvem (GitHub Actions)

1. Crie um repositório no GitHub e envie todo o conteúdo desta pasta.
2. O workflow `.github/workflows/android.yml` roda sozinho a cada push
   (ou manualmente em **Actions → Build APK → Run workflow**).
3. Ao terminar, baixe o artefato **TvBoxLauncher-apk** (debug e release, ambos assinados com a chave de debug).

O workflow usa JDK 17 e Gradle 8.7 instalados pela action `gradle/actions/setup-gradle`,
portanto não é necessário o `gradle-wrapper.jar` no repositório. Para usar `./gradlew` localmente,
execute uma vez `gradle wrapper --gradle-version 8.7`.

Versões: Gradle 8.7 · AGP 8.5.2 · Kotlin 1.9.24 · compileSdk/targetSdk 34 · minSdk 26.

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
   Equivalente manual: `adb shell wm size 1080x1920` e `adb shell wm density 240`
   (restaurar: `adb shell wm size reset` e `adb shell wm density reset`).
4. **Brilho mínimo AMOLED**: botão *Permitir Ajuste de Brilho* → ativar "Modificar configurações do sistema".
5. **Bateria**: botão *Liberar Otimização de Bateria* → *Remover otimização* e depois
   *Suspensão profunda (Samsung)* → Limites de uso em segundo plano → tirar o app de
   "Apps em suspensão profunda" e colocar em "Apps que nunca entram em suspensão".

## Organizar a Home

A grade tem três seções: **Favoritos** (no topo, com ★), **Todos os apps** e **Ocultos**.
Segure OK no controle (ou faça um toque longo, ou aperte MENU) sobre um app para abrir o menu:

- *Fixar na Home* → o app vai para Favoritos (sai de "Todos os apps").
- Nos favoritos: *Mover para a esquerda / direita / início* e *Desafixar da Home*.
- *Ocultar da grade* → o app some. O botão **Mostrar ocultos (N)** exibe a seção Ocultos,
  onde dá para *Reexibir* ou *Reexibir e fixar na Home*.
- *Info do app / desinstalar*.

A escolha fica salva no aparelho e continua valendo depois de reiniciar.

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
  AppListAdapter.kt                  grade com seções (Favoritos/Todos/Ocultos) e foco destacado
  HomeLayoutStore.kt                 favoritos ordenados e apps ocultos (SharedPreferences)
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
