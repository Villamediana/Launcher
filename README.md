<div align="center">

# 🌿 Launcher

**Um launcher Android calmo.**

Sem feed, sem barulho — só a sua tela inicial, do jeito que você desenhar. E um assistente que só aparece quando você chama.

![Android](https://img.shields.io/badge/Android-8.0+-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)
![Versão](https://img.shields.io/github/v/release/Villamediana/Launcher?label=vers%C3%A3o&color=222)

</div>

---

## ✍️ Desenhe para abrir

O que mais faz falta depois de usar: **gestos desenhados com dois dedos**.
Um círculo abre a câmera, um "M" abre a música. Na home e na gaveta.

Cada gesto abre um app, o que você escolher.

## O que tem

- 🏠 **Home clássica** — o relógio grande, a temperatura e os seus favoritos.
- 🧩 **Widgets que você arrasta** — relógio, música tocando, agenda, notificações e mapa.
- 🔎 **Gaveta que entende você** — busca tolerante a erro de digitação e acento, índice alfabético na borda, apps ocultos, apelidos e atalhos. Se não for um app, a mesma busca vira pergunta ao assistente ou pesquisa na web.
- 🌄 **Papel de parede** — papel ou uma foto sua, tema claro e escuro.
- 📖 **Tema Papel** — o launcher inteiro como papel de verdade: creme, grão, tinta marrom e letra de livro.
- 🎙️ **Assistente** — o botão de assistente do celular abre uma pílula por cima de qualquer app, com a conversa de antes: você fala ou escreve, ele busca na web (com fotos e fontes), abre apps, liga a lanterna, põe timer, lê sua agenda, acha endereços no mapa mesmo ditos de qualquer jeito e lembra das últimas 3 conversas (com o que fez, as fotos e as fontes) por meia hora. Aperte o botão de novo para falar e mais uma vez para mandar, ou segure a pílula e solte, como um walkie-talkie. Usa o **seu** Azure AI Foundry (endpoint + chave nos Ajustes, a chave fica cifrada no celular), com dois modelos: um que pensa e um que ouve (gpt-4o-mini-transcribe, ou o reconhecimento do próprio celular).
- 📝 **Notas e listas** — peça "anota isso" ou "monta um checklist pra praia" e fica salvo; depois é só perguntar o que você anotou ou mandar riscar e acrescentar. A lista aparece no cartão já pronta para marcar, e em Ajustes › Apps você escreve, marca e apaga à mão.
- 🌐 **Navegador** — um navegador de verdade dentro do launcher (em Ajustes › Apps), com abas, sites fixados e downloads. Você entra uma vez nos seus sistemas e o login fica. O assistente usa o mesmo navegador: lê a página, escreve o que precisa e mexe em qualquer tela sozinho, mesmo com tudo fechado; quem quiser ver toca em "Mostrar".
- 👁️ **Acompanhamentos** — peça para acompanhar um pedido, um preço, uma página: o assistente volta a olhar sozinho nos horários que fizerem sentido, com o app fechado, e só avisa quando há novidade. Muda, pausa e apaga por conversa ou na lista, no cartão do assistente e nos Ajustes.
- 🔌 **MCP** — conecte qualquer servidor MCP (Streamable HTTP) nos Ajustes do assistente: login padrão (OAuth, abre no navegador e volta sozinho) ou token fixo. As ferramentas do servidor viram funções do assistente, cada uma com seu botão liga/desliga (agrupadas, tudo recolhido). Ele encadeia tarefas sozinho, sem pedir aprovação — busca, lê, envia — e só pergunta quando falta algo ou um segredo salvo vai sair do celular.
- 🧠 **Memória** — o assistente monta um grafo do que aprende (você, pessoas, lugares, contas, preferências e as ligações entre eles), só no celular. A cada pergunta só entra o que tem a ver com ela. Senhas ficam lacradas no keystore do Android.
- 📍 **Rotinas** — o app do ônibus no ponto, o da catraca no trabalho: o launcher aprende no próprio celular e oferece com um toque.
- 💾 **Backup do Android** — gestos, papel de parede, notas e listas voltam quando você troca de celular.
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
  ai/          Foundry, assistente e funções do celular
  ai/mcp/      cliente MCP (Streamable HTTP), login OAuth, ferramentas
  ai/follow/   acompanhamentos: o que olhar de novo, quando, e o aviso
  ai/memory/   grafo de memória do assistente
  notes/       notas e listas: as telas, o arquivo e a função do assistente
  assist/      a pílula e o cartão de resposta
  routine/     rotinas por lugar e hora
```

- `applicationId`: `com.villamediana.launcher` — o código Kotlin continua no pacote `com.aura.launcher`.
- Nasceu do LauncherAI. A IA voltou em outra forma: só a sua conta do Foundry, chamadas sem estado e o prefixo fixo marcado para o cache (`ai/Foundry.kt`).

### Assistente e economia

- Responses API v1 (`/openai/v1/responses`), `store: false`, `max_output_tokens`.
- Cache: instruções e ferramentas sempre iguais e primeiro; data, lugar e pergunta vão no fim. GPT-5.6+ recebe `prompt_cache_breakpoint` + `prompt_cache_options`; GPT-4.1 a 5.5, `prompt_cache_retention: 24h`; todos, `prompt_cache_key`. Medido no gpt-5.6-luna: 99% da entrada vem do cache a partir do segundo pedido.
- Comando que só age (abrir app, lanterna, timer) é **uma** chamada só.
- MCP e memória respeitam o cache: a nota fixa do servidor entra no prefixo (muda só se o servidor mudar), a lista de ferramentas mantém a ordem do servidor (muda só quando você liga/desliga uma), e a memória entra depois, só com o que bate com a pergunta. Respostas de ferramenta cortadas em 8 mil caracteres; ferramentas desligadas nem são enviadas.
- A primeira pergunta depois de um tempo parado não espera: ao abrir o cartão a conexão já abre, e quando a pessoa começa a falar um pedido mínimo aquece o cache se ele esfriou.

---

<div align="center">
<sub>Feito por <a href="https://github.com/Villamediana">Miguel Villamediana</a> · menos tela, mais vida 🌿</sub>
</div>
