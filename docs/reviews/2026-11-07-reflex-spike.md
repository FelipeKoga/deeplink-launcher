# Reflex no DeepLink Launcher: relatório do spike headless

Data: 2026-11-07
Objetivo: provar, no código atual e **sem mover módulos**, que os `:feature:*:impl` podem ser dirigidos headless na JVM no estilo Reflex (`ls`/`do`, fixtures e guard). Também medir, e encontrar o que quebra.
Código: [2026-11-07-reflex-spike.patch](2026-11-07-reflex-spike.patch) (780 linhas: `settings.gradle.kts` + `tools/reflex-spike/`). Ele foi desenvolvido no worktree `.claude/worktrees/reflex-spike`, branch `spike/reflex-headless`, **sem commit**.
Contexto: [estudo](2026-11-07-reflex-study.md) · [desafios](2026-11-07-reflex-challenges.md).

## 1. Como reproduzir

```bash
git apply docs/reviews/2026-11-07-reflex-spike.patch

# jornadas + amostra de `ls`
./gradlew :tools:reflex-spike:runSpike -q

# estabilidade: N repetições de cada jornada (opcional: filtrar por nome)
./gradlew :tools:reflex-spike:runSpike -q -PspikeArgs="--repeat=50"
./gradlew :tools:reflex-spike:runSpike -q -PspikeArgs="--repeat=300" -PreflexOnly=favorite

# REPL NDJSON (o que um agente usaria)
printf '%s\n' '{"cmd":"ls"}' '{"cmd":"do","action":"OnInputChanged","args":{"text":"myapp://x"}}' '{"cmd":"ls"}' \
  | ./gradlew :tools:reflex-spike:runSpike -q -PspikeArgs="--repl"

# reproduções de falha de infraestrutura
./gradlew :tools:reflex-spike:runSpike -q -PspikeArgs="--no-collect"   # WhileSubscribed congela (D-20)
./gradlew :tools:reflex-spike:runSpike -q -PspikeArgs="--no-main"      # sem Dispatchers.Main (D-19)

git apply -R docs/reviews/2026-11-07-reflex-spike.patch   # desfazer
```

O patch aplica limpo sobre `main` @ `ce70ebe5` (verificado com `git apply --check`).

## 2. O que o spike contém

| Arquivo | Papel Reflex |
|---|---|
| `tools/reflex-spike/build.gradle.kts` | Módulo KMP só `jvm()`. Depende dos `impl` de home/deeplink e dos `core` de produção. Task `runSpike` (JavaExec, `java.awt.headless=true`, `-Djava.security.manager=allow`) |
| `Fixtures.kt` | **Fixtures só nas bordas:** SQLite in-memory, DataStore em diretório temporário, `DeviceBridge` fake (com `Process` fake: exit 0 para links "abríveis", exit 1 com stderr do `am start` para o resto), `DeepLinkTargetStateManager` fixo em `Device`, `AnalyticsTracker` gravador e clipboard local. Inclui o **`Guard`** (`SecurityManager` que bloqueia `exec` e `connect` não-loopback e registra mesmo se engolido) |
| `Introspection.kt` | `IntrospectionNode` (`name`, `state()` JSON, `actions`, `child`) e `reflectToJson`: projeção genérica por reflexão, provisória até existir `@Serializable` (estudo §6.3) |
| `Session.kt` | App headless: `koinApplication` **isolado** com os módulos de produção mais o override de fixtures. Back stack de propriedade do core (consome `AppNavigator.destination`). `ViewModelStore` por entrada. Coletor mantido por entrada (D-20). Ação `back` emprestada pelo container. `ls`/`send`/`expect` (polling de 5 ms com timeout, estilo `precondition`/`do`) |
| `ReflexSpike.kt` | `main`: jornadas, `--repeat`, `--repl` (NDJSON stdin/stdout), `--no-main`, `--no-collect`, `--no-guard` |

**Código de produção usado sem alteração:**
- `HomeViewModel` e `DeepLinkDetailsViewModel`;
- `DeepLinkRepositoryImpl`, `FolderRepositoryImpl` e `GetDeepLinksAndFolderStreamImpl`;
- `EnrichDeepLinksForListImpl`, `EnrichDeepLinkForDetailsImpl` e `GetAutoSuggestionLinksImpl`;
- `LaunchDeepLinkImpl.jvm`, `ValidateDeepLinkImpl.jvm` e `GetDeepLinkMetadataImpl.jvm`;
- `PreferencesDataStore`, `AppNavigatorImpl`, `CoroutineDebouncer` e o schema SQLDelight.

## 3. Jornadas

Todas usam o mesmo vocabulário do CLI (`send("Action", args)` e `expect { estado }`) e só observam o que o `ls` mostraria.

| Jornada | Passos | Afirma |
|---|---|---|
| launch new link opens details and saves history | type `myapp://product/42` → `LaunchInputDeepLink` → `back` | foco em `DeepLinkDetails` com o link. Ao voltar, histórico com 1 item e input limpo. O `DeviceBridge` recebeu o link. Analytics `deeplink_created` |
| unknown link shows error and saves nothing | type `nope://x` → launch | `errorMessage` exato. Continua no Home e o histórico fica vazio |
| favorite from details reflects on home | launch → aguarda details carregado → `ToggleFavorite` → `back` | `isFavorite=true` em details. Aba de favoritos com 1 item |
| search filters history | lança `alpha` e `beta` → `Search("beta")` | só `beta` na lista |
| edit name is debounced and persisted | launch → `Edit` → `OnNameChanged("Product page")` → `EditBack` → `back` | o nome persiste depois do debounce e aparece no Home |
| clipboard deeplink is suggested on empty input | clipboard fixture = `myapp://from-clipboard` → input vazio | existe `Suggestion.Clipboard` em `suggestions` |
| **BUG:** launch right after typing | `OnInputChanged` e `LaunchInputDeepLink` **sem esperar** | abre details (falha: B1) |
| **BUG:** action on details before it loads | `OpenDetails(id)` e `ToggleFavorite` **sem esperar** → `back` | o histórico tem exatamente o link real, favoritado (falha: B2) |

## 4. Resultados

Máquina: Apple M2, Corretto 17.0.13, Gradle daemon quente.

### 4.1 Execução de referência (`--repeat=20`)

```
cold start (Koin + in-memory SQLite + DataStore + first state): 263 ms
suite x20: 160 journeys in 63945 ms
  20/20 pass, p50 21 ms, max 63 ms  launch new link opens details and saves history
  20/20 pass, p50 17 ms, max 21 ms  unknown link shows error and saves nothing
  20/20 pass, p50 25 ms, max 29 ms  favorite from details reflects on home
  20/20 pass, p50 39 ms, max 69 ms  search filters history
  20/20 pass, p50 335 ms, max 346 ms  edit name is debounced and persisted
  20/20 pass, p50 19 ms, max 25 ms  clipboard deeplink is suggested on empty input
  1/20 pass, p50 2007 ms, max 2027 ms  BUG: launch right after typing (no frame in between)
  0/20 pass, p50 1028 ms, max 1036 ms  BUG: action on details before it loads
```

- O tempo por jornada inclui criar e fechar uma sessão nova (Koin + DB + DataStore). Os ~64 s da suíte são quase todos timeouts das duas jornadas de bug (2 s e 1 s × 20).
- O cold start do primeiro processo é 263–489 ms. As sessões seguintes, no mesmo processo, ficam na casa das dezenas de ms.
- Comparação com o artigo: *"a couple hundred milliseconds without a device"* por teste. Aqui foi uma ordem de grandeza abaixo, porque não há rede nem fixtures GraphQL.

### 4.2 Estabilidade

| Execução | Resultado |
|---|---|
| `--repeat=50` (todas) | 6 jornadas corretas: 299/300 verdes. A única falha estava em "favorite", que na época **não esperava o details carregar** (ver §4.3) |
| `--repeat=300 -PreflexOnly=favorite` (versão antiga) | 299/300. A falha mostrou `isFavorite:false` com a tela já focada, o que levou ao B2 |
| `--repeat=100 -PreflexOnly=details` (depois de corrigir a jornada para aguardar o carregamento, como um usuário) | 100/100 "favorite" e 100/100 "launch" |
| `--repeat=20` (referência, §4.1) | 120/120 nas jornadas corretas |

**Conclusão:** o harness em si não teve flake. A única intermitência observada era um bug do app (B2) aparecendo por timing.

### 4.3 Bugs encontrados

**B1: lançar logo depois de digitar lança o link vazio** (69/70 execuções).
`HomeViewModel.kt:153` lê `uiState.value.deepLinkInputState.text`. `uiState` é `combine(...).stateIn(...)` e ainda não recalculou depois do `launchInput.update`. `ls` depois da falha:

```json
{"name":"Home","state":{"deepLinks":[],"deepLinkInputState":{"text":"myapp://race",
 "errorMessage":"No app found to handle this deep link: ","suggestions":[]}, …}}
```

Correção mínima: ler `launchInput.value`. Correção estrutural: estado único em `reduce` (estudo §6.2).

**B2: ação antes do details carregar grava um deeplink fantasma** (41/41 execuções).
`DeepLinkDetailsViewModel.kt:82` (`initialValue = DeepLink.empty`) mais `toggleFavorite()` (`:248-252`) com `deepLink.value.copy(...)`. `ls` do Home depois de `back`:

```json
"deepLinks":[
  {"deepLink":{"id":"bc136e87-…","link":"myapp://early","isFavorite":false, …}},
  {"deepLink":{"id":"","link":"","isFavorite":true,"lastLaunchedAt":null, …}}   ← fantasma
],
"favorites":[{"deepLink":{"id":"","link":"","isFavorite":true, …}}]
```

Na UI isso exige tocar na estrela antes do primeiro emit do SQLDelight (improvável, mas possível em device lento). Para um agente é imediato. Correção: estado `Loading` sem actions de edição (D-09). Isso também fecha o F12 do review de setembro.

### 4.4 Falhas de infraestrutura reproduzidas de propósito

| Flag | Saída | Desafio |
|---|---|---|
| `--no-main` | `IllegalStateException: Module with the Main dispatcher is missing…` (da `AppCoroutineScope`/`viewModelScope`) | D-19 |
| `--no-collect` | `Without a collector, 500ms after OnInputChanged the state text is: ''` | D-20 |
| (sem o fixture de clipboard) | `InstanceCreationException … GetDeepLinkFromClipboard … Caused by: java.awt.HeadlessException at HeadlessToolkit.getSystemClipboard` | D-13 |
| guard self-check | `guard violations: [process exec: adb]` (de um `ProcessBuilder("adb","devices")` dentro de `runCatching`) | D-23 |

### 4.5 Amostra do protocolo

`ls` no Details depois de lançar (formato `reflectToJson`; `$type` é o nome da classe):

```json
{
  "name": "DeepLinkDetails",
  "stack": "Home > DeepLinkDetails",
  "state": {
    "$type": "Launch",
    "details": {
      "deepLink": { "id": "6ef3307c-…", "link": "myapp://product/42", "name": null, "isFavorite": false,
                    "lastLaunchedAt": "2026-11-07T02:27:07.906", "folder": null, "targetPackage": null },
      "metadata": { "scheme": "myapp", "host": "product", "path": "/42", "query": null },
      "handlerInfo": "Unavailable", "icon": null
    },
    "showFolder": true, "folders": [], "availableHandlers": []
  },
  "actions": "Launch, ToggleFavorite, Edit, EditBack, OnNameChanged, Delete, back"
}
```

REPL (uma linha por comando, erros também em JSON):

```
→ {"cmd":"do","action":"Nope"}
← {"error":"Action 'Nope' not available on Home: [OnInputChanged, LaunchInputDeepLink, Search, ToggleFavorite, OpenDetails, OnOnboardingShown]"}
```

Custo de uma chamada via Gradle (`--repl` com um `ls`): **~3,1 s**. Por isso o CLI real precisa de `installDist` e sessão persistente (D-24).

## 5. O que o spike precisou "trapacear" (e vira trabalho real)

| Contorno no spike | Por quê | Trabalho real |
|---|---|---|
| `Unsafe.allocateInstance` + troca de campo em `GetDeepLinkFromClipboard` | classe `expect/actual` sem interface que lê o clipboard no construtor | interface `ClipboardReader` (D-13) |
| Reflexão Java para criar `DeepLinkDetailsViewModel` e enviar `LaunchAction`/`EditAction` | VM e actions `internal` ao `impl` | nó de introspecção dentro do `impl`, contribuído por DI (D-22) |
| `SavedStateHandle(mapOf("id"…, "showFolder"…))` | VM lê a rota com `toRoute()` | rota por construtor (D-04) |
| Override de `DeepLinkLauncherDatabase` inteiro, replicando o adapter | `DriverFactory` `internal` | `:core:database:testing` (D-14) |
| Back stack reconstruído do `Channel` | navegação não é estado | `Navigator.backStack: StateFlow` (D-01, D-02) |
| `reflectToJson` por reflexão de campos | estado não é `@Serializable` | `@Serializable` em State e Action (estudo §6.3) |
| Adaptador ID → objeto nas actions (`ToggleFavorite {id}`) | actions carregam entidades | actions por ID (D-12) |
| Coletor mantido por entrada | `stateIn(WhileSubscribed)` | `ReflexStore` com `MutableStateFlow` fonte da verdade (D-20) |
| `onMain` reentrante (um `runBlocking` aninhado na thread Main travou a 1ª versão) | interação síncrona com o VM a partir do CLI | a API do CLI despacha tudo numa única fila Main, sem `runBlocking` aninhado |

## 6. Limites do spike

- Só Home e DeepLinkDetails têm nós. FolderDetails, LinkDeepLinkForFolder, AddFolder, Settings e Import/Export viram "rota opaca" (nome mais argumentos, sem actions).
- Sem bridge para o app real, sem iOS e sem Android: tudo é JVM.
- O `reflectToJson` expõe nomes de campos internos. O formato final deve vir de `@Serializable`.
- Os números são de máquina local, não de CI.
