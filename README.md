<div align="center">

# 🌿 Launcher

**Um launcher Android calmo.**

Sem feed, sem assistente, sem barulho — só a sua tela inicial, do jeito que você desenhar.

![Android](https://img.shields.io/badge/Android-8.0+-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)
![Versão](https://img.shields.io/badge/vers%C3%A3o-1.2.3-222)

</div>

---

## ✍️ Desenhe para abrir

O que mais faz falta depois de usar: **gestos desenhados com dois dedos**.
Um círculo abre a câmera, um "M" abre a música. Na home e na gaveta.

Cada gesto abre um app, o que você escolher.

## O que tem

- 🏠 **Home clássica** — o relógio grande, a temperatura e os seus favoritos.
- 🧩 **Widgets que você arrasta** — relógio, música tocando, agenda, notificações e mapa.
- 🔎 **Gaveta que entende você** — busca tolerante a erro de digitação e acento, índice alfabético na borda, apps ocultos, apelidos e atalhos.
- 🌄 **Papel de parede** — papel ou uma foto sua, tema claro e escuro.
- 📖 **Tema Papel** — o launcher inteiro como uma tela de e-ink: só tinta e papel, letra de livro, sem animação, a página "pisca" ao trocar.
- 💾 **Backup** — gestos, papel de parede, preferências e listas num arquivo só.
- 🌍 **Português, español, English.**

## Compilar

Precisa de **JDK 21** e do **Android SDK**.

```bash
export JAVA_HOME=~/jdk-21 ANDROID_HOME=~/android-sdk
./gradlew :app:testDebugUnitTest      # testes
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
```

<details>
<summary><b>Build de release assinado</b></summary>

<br>

A chave de assinatura **não fica no repositório**. Para gerar um APK de release, crie na raiz do projeto um `keystore.properties` (ignorado pelo git):

```properties
storeFile=minha-chave.jks
storePassword=…
keyAlias=…
keyPassword=…
```

```bash
./gradlew :app:assembleRelease        # app/build/outputs/apk/release/app-release.apk
```

Sem esse arquivo, o build de release sai sem assinatura — o de debug funciona normalmente.

</details>

## Por dentro

```
app/src/main/java/com/aura/launcher/
  apps/        índice e busca da gaveta
  gestures/    reconhecimento dos gestos desenhados
  ui/home      home, widgets e camada de gestos
  ui/drawer    gaveta de apps
  ui/settings  configurações
  ui/theme     temas e papel de parede
```

- `applicationId`: `com.villamediana.launcher` — o código Kotlin continua no pacote `com.aura.launcher`.
- Nasceu do LauncherAI: é o mesmo launcher, com tudo que era de IA removido.

---

<div align="center">
<sub>Feito por <a href="https://github.com/Villamediana">Miguel Villamediana</a> · menos tela, mais vida 🌿</sub>
</div>
