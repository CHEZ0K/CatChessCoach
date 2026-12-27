# ADR-001: Нативный Stockfish ARM64 и архитектура UCI-транспорта (`:core:engine`)

- **Статус:** Принято (Proposed -> Accepted for Quality Gate 1)
- **Дата:** 2026-12-27
- **Автор:** Агент 1 — Engine Core & UCI Bridge
- **Модуль:** `:core:engine` (`ru.chezok.catchess.core.engine`)
- **Целевые версии ОС:** Android 10 (API 29) — Android 17 (API 37)
- **Целевой ABI:** `arm64-v8a` (64-bit ARM)
- **Целевые версии движка:** Stockfish 17 / 17.1 / 18 (совместимо с современным UCI-расширением `WDL`, dual-NNUE `EvalFile` / `EvalFileSmall`, `NumaPolicy`)

---

## 1. Контекст и жёсткие платформенные ограничения Android 10–17

Интеграция Stockfish в Android-приложение перестала быть тривиальным «положить бинарник в `assets` и сделать `chmod +x`» начиная с Android 10 (API 29). На текущий момент на архитектуру одновременно давят четыре системных ограничения ОС и Google Play:

1. **SELinux W^X (`targetSdk >= 29`, Android 10+):**
   Процессу `untrusted_app` запрещён `execve()` файлов из любых записываемых директорий приложения (`filesDir`, `codeCacheDir`, `cacheDir`, внешнее хранилище). При попытке запуска такого файла `ProcessBuilder.start()` завершается с `IOException: error=13, Permission denied`, а в `logcat` фиксируется отказ:
   ```text
   avc: denied { execute_no_trans } for path="/data/user/0/ru.chezok.catchess/files/stockfish"
   scontext=u:r:untrusted_app:s0:c... tcontext=u:object_r:app_data_file:s0 tclass=file permissive=0
   ```
   Исключение — `ApplicationInfo.nativeLibraryDir` (`/data/app/~~<hash>/ru.chezok.catchess-<hash>/lib/arm64/`), управляемая `PackageManager` (владелец `system`, права `0755`, read-only для приложения, метка `apk_data_file` / `system`-происхождение, где `execute_no_trans` разрешён политикой платформы для `untrusted_app`).

2. **Упаковка нативных библиотек в AGP 8+ (`useLegacyPackaging` / `android:extractNativeLibs`):**
   - При `useLegacyPackaging = false` (значение по умолчанию в AGP 8.x, эквивалент `android:extractNativeLibs="false"`) `.so`-файлы хранятся в APK **несжатыми** с выравниванием по смещению в ZIP-архиве и **не извлекаются** на файловую систему. Bionic-загрузчик монтирует их напрямую из APK через `dlopen()` + `mmap()` по смещению. Следствие: `File(nativeLibraryDir, "libstockfish.so").exists() == false`, и `ProcessBuilder` падает с `ENOENT` (`error=2, No such file or directory`).
   - При `useLegacyPackaging = true` (эквивалент `android:extractNativeLibs="true"`) `.so`-файлы хранятся в APK **сжатыми** (экономия места при скачивании APK/AAB), а при установке `PackageManager` распаковывает их как реальные файлы в `nativeLibraryDir`. Вызов `ProcessBuilder` по абсолютному пути работает на Android 10–17.

3. **Обязательное выравнивание страниц памяти 16 KB (Android 15–17, требование Google Play):**
   Начиная с Android 15 (API 35) устройства могут работать с размером страницы ядра 16 KB (`PAGE_SIZE = 16384`) вместо 4 KB. Требование действует не только на `dlopen()`-библиотеки, но и на **любой ELF-бинарник**, запускаемый через `execve()`/`ProcessBuilder`: все сегменты `PT_LOAD` обязаны быть выровнены по границе `2**14` (`16384` байт). В NDK r28+ выравнивание 16 KB включено по умолчанию; флаг `-Wl,-z,max-page-size=16384` дополнительно фиксируется явно как защитный инвариант CI.

4. **Размер dual-NNUE весов Stockfish 17/17.1/18:**
   Официальные сборки Stockfish встраивают внутрь бинарника две нейросети: основную (`EvalFile`, ~108–133 MB, например `nn-1c0000000000.nnue` / `nn-1111cefa1111.nnue`) и малую (`EvalFileSmall`, ~6 MB, `nn-37f18f62d772.nnue`). При поставке трёх ARM64-вариантов (`base`, `dotprod`, `i8mm`) встроенные веса утраивают размер APK (до ~350–420 MB). Сборка с `-DNNUE_EMBEDDING_OFF` и вынесением одного общего комплекта `.nnue` в `assets/nnue/` (распаковка в `filesDir/nnue/` с проверкой SHA-256; `.nnue` — это данные, а не исполняемый код, SELinux W^X на чтение не распространяется) устраняет дублирование.

---

## 2. Сравнение архитектурных подходов (Вариант A vs Вариант B)

### Вариант A: Изолированный дочерний процесс (`libstockfish_*.so` + `useLegacyPackaging = true` + `ProcessBuilder`)

Исполняемые PIE-бинарники Stockfish именуются по соглашению `libstockfish_<isa>.so` (обязательный префикс `lib` и суффикс `.so` — иначе `PackageManager` не извлечёт их в `nativeLibraryDir`), размещаются в `src/main/jniLibs/arm64-v8a/` с `useLegacyPackaging = true` и запускаются через `ProcessBuilder` с обменом командами по `stdin`/`stdout`.

Дополнительно в том же `jniLibs/arm64-v8a/` поставляется компактная разделяемая библиотека `libcpudetect.so` (JNI-вызов `getauxval(AT_HWCAP)` / `AT_HWCAP2`).

### Вариант B: In-process JNI-обёртка (`System.loadLibrary("stockfish")` + кольцевые буферы)

Исходный код Stockfish компилируется в разделяемую библиотеку `libstockfish_<isa>.so` (`-shared`), глобальные `std::cin`/`std::cout` заменяются пользовательским `std::streambuf` или очередями/кольцевыми буферами, все вызовы `exit()`/`std::abort()` перехватываются или переписываются, а цикл `UCI::loop()` запускается в выделенном pthread внутри адресного пространства приложения.

### Взвешенная матрица сравнения

Оценки по шкале 1–5 (5 — наилучший инженерный результат).

| Критерий | Вес | Вариант A (`ProcessBuilder`) | Взвеш. A | Вариант B (JNI in-process) | Взвеш. B |
|---|---:|---:|---:|---:|---:|
| Изоляция крашей (`SIGSEGV`, `SIGILL`, `abort`, `OOM`) | 22% | 5 (падает только дочерний процесс; UI и SQLite целы) | 1.10 | 1 (любой краш/SIGILL/OOM убивает весь процесс приложения) | 0.22 |
| Управление памятью (`Hash`/TT, LMK, мгновенное освобождение) | 16% | 5 (при `kill` ядро ОС гарантированно возвращает 100% RAM) | 0.80 | 2 (риск фрагментации, утечек глобального состояния, LMK бьёт по всему приложению) | 0.32 |
| Надёжность отмены и восстановления при зависании | 14% | 5 (`destroyForcibly()` гарантированно убивает зависший процесс) | 0.70 | 2 (поток C++ нельзя безопасно убить извне без UB/deadlock на mutex) | 0.28 |
| Совместимость с Android 15–17 и 16 KB page size | 12% | 4 (требует NDK r28+ 16 KB `PT_LOAD` + `useLegacyPackaging = true`) | 0.48 | 5 (нативная совместимость с `useLegacyPackaging = false`, прямой `mmap` из APK) | 0.60 |
| Простота обновления Stockfish (17 -> 17.1 -> 18 -> dev) | 12% | 5 (нулевые правки C++ ядра, чистый upstream Makefile + `-DNNUE_EMBEDDING_OFF`) | 0.60 | 2 (перепатч `main()`, `cin`/`cout`, глобальных синглтонов, `exit()` при каждом релизе) | 0.24 |
| Google Play policy и дистрибуция AAB | 10% | 4 (`extractNativeLibs="true"` легален при 16 KB alignment; чуть больше места на диске после установки) | 0.40 | 5 (минимальный footprint на диске, эталонная схема AGP по умолчанию) | 0.50 |
| Накладные расходы IPC (latency, CPU) | 6% | 4 (pipe latency ~5–20 мкс; пренебрежимо мало при поиске от 50 мс и 10–50 строк `info`/с) | 0.24 | 5 (in-memory ring buffer, ~1–2 мкс) | 0.30 |
| Отладка, воспроизводимость багов и CI-тестирование | 5% | 5 (те же команды UCI прогоняются 1-в-1 через `adb shell` и в JVM unit-тестах) | 0.25 | 3 (требуется инструментация JNI/NDK и сборка `.so` для каждой среды) | 0.15 |
| Остановка фоновых потоков движка (thermal / battery) | 3% | 5 (гарантированное завершение группы потоков через `SIGKILL` процесса) | 0.15 | 3 (требуется кооперативный флаг остановки и `pthread_join`) | 0.09 |
| **Итого** | **100%** | — | **4.72** | — | **2.70** |

### Итоговое архитектурное решение (ADR-001)

**Принят Вариант A:** поставка трёх ARM64 PIE-исполняемых бинарников Stockfish (`libstockfish_base.so`, `libstockfish_dotprod.so`, `libstockfish_i8mm.so`) в `jniLibs/arm64-v8a/` с `useLegacyPackaging = true`, сборка NDK r28+ с 16 KB выравниванием `PT_LOAD`, внешние общие NNUE-веса (`-DNNUE_EMBEDDING_OFF`) и запуск через `ProcessBuilder` из `context.applicationInfo.nativeLibraryDir`.

**Ключевые обоснования:**
1. Stockfish C++ проектировался как долгоживущий однопроцессный CLI с глобальным состоянием (`Options`, глобальные пулы потоков, TT-аллокатор) и прямыми вызовами `exit()`. Встраивание его в адресное пространство Android-приложения с пользовательскими настройками `Hash`/`Threads` (режим Stockfish Pro) создаёт неприемлемый риск падения всего UI и повреждения транзакций Room при нехватке памяти или `SIGILL`.
2. Принудительное восстановление после зависания поиска (`destroyForcibly()`) и гарантированный возврат RAM (особенно критичный для `Hash` 256–1024 MB при `onTrimMemory`) возможны только на границе процесса ОС.
3. Производительность pipe-транспорта на Android для текстового UCI-протокола (< 200 строк/с) полностью невидима на фоне CPU-времени поиска (миллионы узлов/с).

**Компромиссы и меры снижения риска:**
- *Риск:* `useLegacyPackaging = true` увеличивает объём данных приложения на диске после установки (помимо APK, копируются распакованные бинарники в `nativeLibraryDir`).
  - *Мера:* `-DNNUE_EMBEDDING_OFF` + `llvm-strip --strip-unneeded` + `-Wl,--gc-sections`. Ожидаемый размер одного бинарника без NNUE: ~2.0–3.5 MB (три варианта суммарно < 11 MB).
- *Риск:* Политика Android или Google Play в будущих версиях может ужесточить ограничения на `extractNativeLibs="true"`.
  - *Мера:* Интерфейс `ChessEngine` и парсер `UciParser` полностью изолированы от `ProcessBuilder` через абстракцию `UciTransport` (`stdin`/`stdout` `Flow<String>` + `suspend fun send(line)`). При необходимости переход на Вариант B потребует замены только одной реализации `UciTransport` без изменения верхних слоёв и FSM.

### Конфигурация Gradle и Manifest

```kotlin
// app/build.gradle.kts
android {
    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }
    packaging {
        jniLibs {
            // Обязательно для извлечения libstockfish_*.so в nativeLibraryDir (ProcessBuilder).
            // Выравнивание PT_LOAD 16 KB при этом всё равно ОБЯЗАТЕЛЬНО на Android 15+.
            useLegacyPackaging = true
        }
    }
}
```

```xml
<!-- AndroidManifest.xml (дополнительно дублируется AGP при useLegacyPackaging = true) -->
<application
    android:extractNativeLibs="true"
    ... >
</application>
```

---

## 3. Сборка под ARM64, 16 KB page alignment и рантайм-детекция CPU

### 3.1. Матрица сборок ARM64

Все три варианта собираются из одного commit/tag Stockfish под `aarch64-linux-android` с **Android NDK r28+** (API level 29 минимум для `minSdk = 29` или 26/24 при расширении совместимости; базовый таргет проекта — `aarch64-linux-android29`, т.к. `target` влияет на доступность `aligned_alloc` и системных заголовков Bionic).

| Имя файла в `jniLibs/arm64-v8a/` | `ARCH` (Makefile) | Ключевые флаги компилятора | Инструкции SIMD/NNUE | Целевой класс SoC |
|---|---|---|---|---|
| `libstockfish_base.so` | `armv8` | `-march=armv8-a -DUSE_NEON=8 -DUSE_POPCNT` | Базовый AArch64 NEON (`vaddq`/`vmulq`/`vcnt`) | Любой ARM64 (fallback, старые Cortex-A53/A72) |
| `libstockfish_dotprod.so` | `armv8-dotprod` | `-march=armv8.2-a+dotprod -DUSE_NEON=8 -DUSE_NEON_DOTPROD -DUSE_POPCNT` | `SDOT`/`UDOT` (ARMv8.2-A FEAT_DotProd) | Cortex-A55/A75/A76/A77/A78/X1 (2018+) |
| `libstockfish_i8mm.so` | `armv8-dotprod` + patch / custom `CXXFLAGS` | `-march=armv8.2-a+dotprod+i8mm -DUSE_NEON=8 -DUSE_NEON_DOTPROD -DUSE_I8MM -DUSE_POPCNT` | `SMMLA`/`UMMLA`/`USMMLA` (ARMv8.2+/8.6-A FEAT_I8MM) | Cortex-A510/A710/A715/A720/X2/X3/X4/X925, Snapdragon 8 Gen 1–Elite, Dimensity 9000+ |

Примечания по сборке:
- В зависимости от конкретного релиза Stockfish (17 / 17.1 / 18) наличие макроса `USE_I8MM` и цели `ARCH=armv8-i8mm` проверяется на шаге CI-подготовки исходников: если upstream `src/Makefile` в выбранном теге не определяет отдельный таргет `i8mm`, бинарник собирается с явными `EXTRACXXFLAGS="-march=armv8.2-a+dotprod+i8mm"` поверх `ARCH=armv8-dotprod` (что всё равно позволяет Clang автовекторизовать горячие циклы с `i8mm`, либо подключается опциональный патч NNUE-аккумулятора/слоёв).
- Для NNUE используется флаг `-DNNUE_EMBEDDING_OFF`: бинарники не содержат встроенных `.nnue`-весов.
- Профилируемая сборка (`PGO`): на кросс-компиляции x86_64 -> ARM64 невозможен прямой `profile-build` без эмулятора; используется `build` с `-O3 -flto=thin` (опционально `qemu-aarch64` PGO-прогон на `base` в отдельном CI-шаге при необходимости).

### 3.2. Обязательные флаги компилятора и линковщика (NDK r28+)

```bash
NDK_BIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
CXX="$NDK_BIN/aarch64-linux-android29-clang++"
STRIP="$NDK_BIN/llvm-strip"
OBJDUMP="$NDK_BIN/llvm-objdump"

COMMON_CXXFLAGS=(
  "-O3"
  "-DNDEBUG"
  "-DNNUE_EMBEDDING_OFF"
  "-fPIE"
  "-flto=thin"
  "-ffunction-sections"
  "-fdata-sections"
  "-fvisibility=hidden"
  "-fno-exceptions"
  "-fno-rtti"
)

COMMON_LDFLAGS=(
  "-pie"
  "-static-libstdc++"
  "-Wl,-z,max-page-size=16384"
  "-Wl,-z,common-page-size=16384"
  "-Wl,-z,relro"
  "-Wl,-z,now"
  "-Wl,--gc-sections"
  "-Wl,--exclude-libs,ALL"
  "-llog"
  "-latomic"
)
```

Важные инженерные замечания:
- `-static-libstdc++` исключает зависимость исполняемого бинарника от `libc++_shared.so` в `nativeLibraryDir` и гарантирует, что `execve()` не упадёт с `CANNOT LINK EXECUTABLE: library "libc++_shared.so" not found` при смене `LD_LIBRARY_PATH`.
- Примечание про `-fno-exceptions -fno-rtti`: если конкретная ревизия Stockfish использует исключения/RTTI в опциональном коде, эти два флага опускаются (проверяется при фиксации тега в CI).
- `-Wl,-z,max-page-size=16384` и `-Wl,-z,common-page-size=16384` гарантируют выравнивание всех `PT_LOAD` сегментов на 16 KB (даже если билд-скрипт случайно запущен с NDK r27).
- В конце сборки выполняется `$STRIP --strip-unneeded libstockfish_<isa>.so`.

### 3.3. Верификация выравнивания ELF 16 KB (обязательный gate в CI)

После линковки каждого `.so` (включая `libstockfish_*.so` и `libcpudetect.so`) CI-пайплайн обязан выполнить проверку:

```bash
"$OBJDUMP" -p libstockfish_dotprod.so | grep LOAD
```

Ожидаемый корректный вывод (все строки `LOAD` содержат `align 2**14` или больше, т.е. `2**16`):

```text
    LOAD off    0x0000000000000000 vaddr 0x0000000000000000 paddr 0x0000000000000000 align 2**14
    LOAD off    0x0000000000180000 vaddr 0x0000000000180000 paddr 0x0000000000180000 align 2**14
    LOAD off    0x000000000018c000 vaddr 0x000000000018c000 paddr 0x000000000018c000 align 2**14
```

Любой сегмент с `align 2**12` (4 KB) означает **блокировку сборки** (CI exit code 1). Дополнительно проверяется:
- `$OBJDUMP -d libstockfish_base.so | grep -E '\b(sdot|udot|smmla|ummla)\b'` — должно быть пусто (защита от случайной утечки продвинутых инструкций в базовый бинарник).
- `$OBJDUMP -h libstockfish_dotprod.so | grep -q '.text'` и `file libstockfish_dotprod.so` -> `ELF 64-bit LSB pie executable, ARM aarch64`.
- Проверка итогового APK через `zipalign -c -P 16 -v 4 CatChessCoach-arm64.apk`.

### 3.4. Рантайм-детекция CPU-инструкций и защита от `SIGILL`

Для выбора оптимального бинарника без риска падения с `SIGILL` (exit status `132` = `128 + 4`) используется двухуровневая детекция:

1. **Первичный источник — `getauxval()` в мини-библиотеке `libcpudetect.so` (C):**
   - `<sys/auxv.h>` и `<asm/hwcap.h>` (ядро Linux UAPI):
     - `AT_HWCAP` (`16`) -> `HWCAP_ASIMDDP` = `1UL << 20` (`0x00100000`)
     - `AT_HWCAP2` (`26`) -> `HWCAP2_I8MM` = `1UL << 13` (`0x00002000`)
   ```c
   #include <jni.h>
   #include <sys/auxv.h>
   #include <stdint.h>

   #ifndef AT_HWCAP
   #define AT_HWCAP 16
   #endif
   #ifndef AT_HWCAP2
   #define AT_HWCAP2 26
   #endif
   #ifndef HWCAP_ASIMDDP
   #define HWCAP_ASIMDDP (1UL << 20)
   #endif
   #ifndef HWCAP2_I8MM
   #define HWCAP2_I8MM (1UL << 13)
   #endif

   // bit 0: asimddp (dotprod), bit 1: i8mm
   JNIEXPORT jint JNICALL
   Java_ru_chezok_catchess_core_engine_CpuFeaturesNative_readArm64FeatureMask(
       JNIEnv* env, jobject thiz
   ) {
       (void)env;
       (void)thiz;
       unsigned long hwcap = getauxval(AT_HWCAP);
       unsigned long hwcap2 = getauxval(AT_HWCAP2);
       jint mask = 0;
       if ((hwcap & HWCAP_ASIMDDP) != 0UL) {
           mask |= 1;
       }
       if ((hwcap2 & HWCAP2_I8MM) != 0UL) {
           mask |= 2;
       }
       return mask;
   }
   ```
   `libcpudetect.so` компилируется с `-march=armv8-a` и `-Wl,-z,max-page-size=16384` (NDK r28+), поэтому безопасно загружается через `System.loadLibrary("cpudetect")` на любом ARM64-устройстве.

2. **Fallback при сбое `loadLibrary("cpudetect")` или нулевой маске — парсинг `/proc/cpuinfo`:**
   Читается строка `Features\t: ...`, разбивается по пробельным символам на точные токены (`Set<String>`, исключая ложные совпадения по подстроке):
   - `"asimddp"` -> `hasDotProd = true`
   - `"i8mm"` -> `hasI8mm = true`
   Примечание: на отдельных кастомных ROM/эмуляторах `/proc/cpuinfo` может быть частично усечён SELinux, поэтому при ошибке чтения используется безопасный минимум `base`.

3. **Порядок выбора и цепь отката (`i8mm` -> `dotprod` -> `base`):**
   - Выбор кандидата:
     1. Если `hasI8mm && hasDotProd && fileExists("libstockfish_i8mm.so")` -> `Arm64Isa.I8MM`.
     2. Иначе если `hasDotProd && fileExists("libstockfish_dotprod.so")` -> `Arm64Isa.DOTPROD`.
     3. Иначе -> `Arm64Isa.BASE`.
   - Защита от асимметричных/бракованных ядер big.LITTLE и неточных флагов эмуляторов (например, ARM translation layers):
     - Если процесс при старте или handshake завершается с кодом `132` (`SIGILL`), `134` (`SIGABRT`) или `139` (`SIGSEGV`) на этапе `STARTING`/`HANDSHAKING` до получения `uciok`, движок автоматически спускается на следующий уровень (`I8MM` -> `DOTPROD` -> `BASE`) и записывает проблемный ISA в локальный чёрный список (ключ: `Build.FINGERPRINT + ":" + BuildConfig.VERSION_CODE`), чтобы не тратить время на повторные падения при следующих запусках приложения.
     - Пользователь в Stockfish Pro (Агент 2) видит текущий активный ISA и может принудительно понизить его (но не выше фактически поддерживаемого).

4. **Развёртывание NNUE-весов (`-DNNUE_EMBEDDING_OFF`):**
   - В `assets/nnue/` лежат `nn-<main>.nnue` и `nn-37f18f62d772.nnue`.
   - Перед первым запуском `EngineAssetInstaller` атомарно распаковывает их во временный файл `.tmp`, проверяет размер и SHA-256 и выполняет `renameTo()` в `filesDir/nnue/`.
   - Пути передаются движку во время handshake через `setoption name EvalFile value <absPath>` и `setoption name EvalFileSmall value <absPath>`.
   - Если оба файла уже существуют и совпадает маркер версии + SHA-256 (или размер+mtime с сохранённым хешем), повторное копирование пропускается.

---

## 4. Спецификация протокола UCI для Stockfish 17 / 17.1 / 18

### 4.1. Потоковая модель транспорта

Запуск процесса:
- `ProcessBuilder(binaryPath).directory(workDir).redirectErrorStream(false).start()`.
- `workDir` = `filesDir/nnue/` (упрощает поиск файлов при относительных путях, хотя всегда дополнительно передаются абсолютные пути).
- Три независимых корутины/канала на `Dispatchers.IO`:
  1. **Writer:** единственный сериализующий `Channel<String>(capacity = Channel.UNLIMITED)` (или `Mutex`-защищённый `BufferedWriter` с обязательным `\n` и `flush()` после каждой команды). Гарантирует отсутствие перемешанных байт при конкурентных вызовах.
  2. **Stdout Reader:** читает строки через `BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8), 65536)` и отправляет в FSM/парсер.
  3. **Stderr Drain:** непрерывно вычитывает `process.errorStream` в кольцевой буфер последних 64 строк для диагностики крашей (предотвращает deadlock по заполнению OS pipe buffer 64 KB).

Окончания строк нормализуются (`\r\n` и `\n` обрабатываются `readLine()`; при ручной записи всегда используется `\n`).

### 4.2. Жизненный цикл и Handshake

Строгая последовательность инициализации (до прихода `readyok` команды `position`/`go` не отправляются):

1. `STARTING`: запуск `ProcessBuilder`, создание читателей `stdout`/`stderr`.
2. `HANDSHAKING`:
   - Клиент -> Движок: `uci`
   - Движок -> Клиент:
     - `id name Stockfish 17.1` (или 17 / 18)
     - `id author the Stockfish developers (see AUTHORS file)`
     - Набор строк `option name <name> type <check|spin|combo|button|string> [default <val>] [min <n>] [max <n>] [var <v>]*`
     - `uciok`
   - Парсинг `option` поддерживает пробелы в именах (например, `Debug Log File`, `Clear Hash`, `Move Overhead`, `Slow Mover`, `UCI_ShowWDL`, `EvalFile`, `EvalFileSmall`, `NumaPolicy`, `SyzygyPath`, `SyzygyProbeDepth`, `Syzygy50MoveRule`, `SyzygyProbeLimit`, `UCI_LimitStrength`, `UCI_Elo`, `UCI_Chess960`, `MultiPV`, `Threads`, `Hash`, `Ponder`, `nodestime`).
   - Сразу после `uciok` клиент применяет стартовые опции в следующем порядке:
     1. `setoption name EvalFile value <absMainPath>` (если опция присутствует и сборка без embedded NNUE)
     2. `setoption name EvalFileSmall value <absSmallPath>` (если опция присутствует и сборка без embedded NNUE)
     3. `setoption name NumaPolicy value none` (если опция присутствует; предотвращает сбои/перекосы `libnuma` привязки на Android big.LITTLE)
     4. `setoption name UCI_ShowWDL value true`
     5. Остальные опции из конфигурации (`Threads`, `Hash`, `MultiPV`, `Move Overhead`, `UCI_LimitStrength`, `UCI_Elo`, `SyzygyPath`, ...). Для `button` значение **не** передаётся: `setoption name Clear Hash`.
   - Клиент -> Движок: `isready`
   - Движок -> Клиент: `readyok` (подтверждает, что `.nnue`-файлы прочитаны, таблица `Hash` выделена и потоки готовы).
3. Переход в `READY`.

Примечание по времени handshake: первичное чтение 108–133 MB `.nnue`-файла и выделение `Hash` (например, 256 MB) на бюджетных eMMC-накопителях занимает до 3–6 с. Поэтому таймаут handshake задаётся с запасом (см. Раздел 7.2).

### 4.3. Команда `position` и стратегия длинных партий

Формат:
```text
position startpos [moves <m1> <m2> ...]
position fen <board> <side> <castling> <enpassant> <halfmove> <fullmove> [moves <m1> <m2> ...]
```

Правила формирования:
- Если партия началась со стандартной позиции и длина истории ходов <= 250 полуходов: передавать `position startpos moves ...`. Это обязательно для корректной детекции **троекратного повторения** и **правила 50 ходов** самим движком.
- Если передаётся произвольная позиция (анализ FEN, задача, Game Review с готовым FEN), передаётся `position fen <fen> moves ...` (желательно от последнего необратимого хода — взятия или хода пешкой, чтобы сохранить историю повторений после него, если `:core:chess` её предоставляет).
- Все ходы передаются в длинной алгебраической UCI-нотации: `e2e4`, `e7e8q` (превращение строго в нижнем регистре). Рокировка в классических шахматах — `e1g1`, `e1c1`, `e8g8`, `e8c8`; в Chess960 (`UCI_Chess960 = true`) — король на свою ладью (`e1h1`, `e1a1`).

### 4.4. Полная спецификация команды `go`

Порядок параметров формируется строго по UCI-стандарту (`searchmoves` всегда последний, так как поглощает все оставшиеся токены до конца строки):

```text
go [ponder] [wtime <ms>] [btime <ms>] [winc <ms>] [binc <ms>] [movestogo <n>]
   [depth <n>] [nodes <n>] [mate <n>] [movetime <ms>] [infinite]
   [searchmoves <move1> <move2> ...]
```

| Параметр | Тип | Смысл | Ограничения / валидация |
|---|---|---|---|
| `ponder` | flag | Поиск во время хода соперника | После хода соперника вызывается `ponderhit` или `stop` |
| `wtime` / `btime` | `Long` (ms) | Остаток времени белых/чёрных | `>= 0`; для игры на часах |
| `winc` / `binc` | `Long` (ms) | Инкремент белых/чёрных на ход | `>= 0` |
| `movestogo` | `Int` | Ходов до следующего контроля | `>= 1` |
| `depth` | `Int` | Ограничение по глубине в полуходах | `1..245` (`MAX_PLY` в Stockfish — 245) |
| `nodes` | `Long` | Лимит просмотренных узлов | `>= 1`; основа детерминированного анализа/ботов |
| `mate` | `Int` | Поиск мата ровно не глубже `mate` ходов | `>= 1` |
| `movetime` | `Long` (ms) | Фиксированное время поиска на ход | `>= 1`; нельзя смешивать с `infinite` |
| `infinite` | flag | Бесконечный анализ до команды `stop` | Stockfish не шлёт `bestmove`, пока не придёт `stop` |
| `searchmoves` | `List<String>` | Ограничить поиск указанными ходами | Строго **последний** токен команды; непустой список |

Правило взаимной исключительности:
- `infinite` несовместим с `movetime`, `wtime`, `btime`.
- В Stockfish допустимо комбинировать, например, `depth` + `movetime` (поиск остановится по первому сработавшему условию), но `GoParams` валидирует, что задан хотя бы один критерий остановки (иначе принудительно выставляется `infinite`).

### 4.5. `stop`, `ponderhit`, гонки и защита от «призрачных» `info`/`bestmove`

Самый частый источник багов в UCI-клиентах — чтение устаревших строк `info` или `bestmove` от предыдущего поиска после отправки `stop` и немедленного запуска нового `go`.

**Строгий протокол отмены в `:core:engine`:**
1. Каждый вызов `startSearch(...)` атомарно увеличивает монотонный счётчик `searchGenerationId: Long` (начинается с `1`, никогда не сбрасывается за время жизни `EngineController`, чтобы пережить перезапуск процесса).
2. При вызове `stop()` (или при прерывании новым `startSearch()`):
   - Если FSM в `SEARCHING` или `PONDERING`:
     - FSM переходит в `STOPPING`.
     - В `stdin` отправляется `stop`.
     - Запускается watchdog-таймер `stopTimeoutMs = 2500 ms` (soft warning на 1500 ms, hard kill на 2500 ms).
     - **Запрещено** отправлять следующий `position` / `go` / `setoption` до прихода `bestmove` (или принудительного `RECOVERING` при срабатывании watchdog).
   - Все строки `info`, приходящие в состоянии `STOPPING`, маркируются старым `generationId` (либо отбрасываются из UI-потока анализа, если клиент запросил мгновенное обнуление доски).
   - Строка `bestmove`, пришедшая в `STOPPING`, завершает ожидание, переводит FSM в `READY` и разрешает выполнение следующей команды из очереди.
3. Если клиент запускает новый поиск в момент, когда старый ещё работает, команда сериализуется в `CommandQueue` с автоматическим приоритетным `stop` (коалесценция: если подряд пришли 5 изменений позиции при быстром свайпе ходов, промежуточные отбросятся и после прихода `bestmove` запустится только последний актуальный `position` + `go`).
4. `ponderhit` отправляется только в состоянии `PONDERING` и переводит FSM в `SEARCHING` без изменения `searchGenerationId`.
5. Завершение сессии: `quit` -> ожидание `process.waitFor(500, MILLISECONDS)` -> при таймауте `destroy()` -> ожидание 250 мс -> `destroyForcibly()` -> `TERMINATED`.

### 4.6. `ucinewgame` и когда нужен `Clear Hash`

- **`ucinewgame`:** отправляется **только** при переходе к новой независимой партии или новому несвязанному анализу (сброс эвристик истории, killer-ходов, внутренних счётчиков Stockfish). После `ucinewgame` **обязателен** барьер `isready` -> `readyok` перед первым `position`/`go`.
- **`setoption name Clear Hash`:** кнопка (без `value`), полностью зануляющая хэш-таблицу транспозиций (TT).
  - **Когда нужен:**
    - Переключение `UCI_Chess960` (`false` <-> `true`).
    - Режим строгого детерминированного бенчмарка / тестов воспроизводимости (`Threads=1`, фиксированные `nodes`).
    - Явное действие пользователя «Очистить хэш» в Stockfish Pro.
    - Начало новой независимой партии, если требуется полностью исключить влияние предыдущего дерева (например, после смены уровня слабого бота).
  - **Когда вреден (не отправлять):**
    - Между последовательными ходами одной партии (теряется повторное использование вычисленных поддеревьев).
    - При последовательном двухпроходном Game Review одной партии (Агент 5) — обратный проход по ходам партии выигрывает от тёплой TT.

---

## 5. Точный парсер вывода `info`, `bestmove` и `option`

### 5.1. Поля строки `info`

Все ключи парсятся в один проход по токенам (разделение по пробельным символам с сохранением хвоста для `string` и `pv`). Неизвестные будущие токены (например, из новых сборок Stockfish 18+) **не вызывают ошибку** и пропускаются безопасно.

| Токен | Формат | Тип Kotlin | Семантика и краевые случаи |
|---|---|---|---|
| `depth` | `depth <n>` | `Int` | Текущая глубина основного поиска (ply). |
| `seldepth` | `seldepth <n>` | `Int?` | Выборочная глубина (в quiescence/тактике). |
| `multipv` | `multipv <n>` | `Int` | Индекс линии (`1..MultiPV`). По умолчанию `1`. |
| `score cp` | `score cp <x> [lowerbound\|upperbound]` | `EngineScore.Centipawns` | Оценка в сантипешках **с точки зрения стороны, чей сейчас ход** (НЕ всегда белых!). Может быть отрицательной (`-124`) и нулевой (`0`). |
| `score mate` | `score mate <m> [lowerbound\|upperbound]` | `EngineScore.Mate` | Мат в `m` ходов с точки зрения стороны, чей сейчас ход. `m > 0` — форсированный мат сопернику; `m < 0` — сторона под матом в `\|m\|` ходов; `m == 0` — мат уже на доске (см. `bestmove (none)`). |
| `lowerbound` | флаг после `score` | `ScoreBound.LOWER` | Fail-high на aspiration window: истинная оценка `>= x`. Не перезаписывать ею финальную `EXACT` оценку без проверки флага. |
| `upperbound` | флаг после `score` | `ScoreBound.UPPER` | Fail-low на aspiration window: истинная оценка `<= x`. |
| `wdl` | `wdl <w> <d> <l>` | `WdlStats?` | Вероятности Win / Draw / Loss в промилле (`0..1000`, сумма в норме `1000`; допускается погрешность округления `998..1002` без исключения). Передаётся при `UCI_ShowWDL = true`. Всегда с точки зрения стороны на ходу. |
| `nodes` | `nodes <n>` | `Long` | Число посещённых узлов. Парсить через `toULongOrNull()?.coerceAtMost(Long.MAX_VALUE.toULong())?.toLong()` для защиты от переполнения `Long`. |
| `nps` | `nps <n>` | `Long?` | Узлов в секунду. Аналогичная защита от переполнения. |
| `hashfull` | `hashfull <n>` | `Int?` | Заполненность хэш-таблицы в промилле (`0..1000`). |
| `tbhits` | `tbhits <n>` | `Long?` | Число обращений к таблицам Syzygy. Аналогичная защита от переполнения. |
| `time` | `time <ms>` | `Long?` | Затраченное время поиска в миллисекундах. |
| `currmove` | `currmove <uci>` | `String?` | Текущий анализируемый корневой ход. |
| `currmovenumber` | `currmovenumber <n>` | `Int?` | Порядковый номер `currmove` (`1..numLegalMoves`). |
| `pv` | `pv <m1> <m2> ...` | `List<String>` | Главная линия; поглощает все последующие токены до конца строки (валидация по регулярному выражению `^[a-h][1-8][a-h][1-8][qrbn]?$`, при несовпадении чтение `pv` прекращается). Может отсутствовать или быть пустой. |
| `string` | `string <free text...>` | `String` | Свободный текст до конца строки (например, `info string NNUE evaluation using nn-...`). Не пытаться парсить его как числа/ходы. Отправляется отдельным событием `EngineLog` / `InfoLine.Message`. |

Замечание по `score cp` vs перспективность для UI и аналитики (Агенты 4 и 5):
- Парсер `:core:engine` сохраняет оценку **строго в исходной UCI-перспективе** (side-to-move), без инверсии знака. Конвертация в перспективу белых (`White-relative`) выполняется строго в одном месте (слой `:core:analytics` / `:core:analysis`), чтобы исключить двойную инверсию.

Замечание по `MultiPV`:
- Stockfish отправляет по одной строке `info` на каждый `multipv` индекс (`1`, `2`, ..., `K`).
- `:core:engine` публикует каждое валидное событие `EngineInfo` в `Flow`, а для UI-слоя дополнительно гарантируется, что потребитель агрегирует линии в `Map<Int, EngineInfo>` по ключу `(searchGenerationId, multipv)`. Строка `info` без `pv` и без `score` (например, промежуточный `currmove` / `currmovenumber`) маркируется как `isProgressOnly` (или отдельный sealed-вариант), чтобы не затирать последнюю полную линию.

### 5.2. Строка `bestmove`

Формат:
```text
bestmove <best> [ponder <ponderMove>]
```

Краевые случаи:
- `bestmove (none)` — нет легальных ходов (мат или пат) либо мгновенная остановка на терминальной позиции. Возвращается `BestMoveResult(move = null, ponderMove = null, isNone = true)`.
- `bestmove 0000` — устаревший синоним `(none)` в сторонних инструментах/старых движках; нормализуется к `move = null, isNone = true`.
- `bestmove e2e4 ponder (none)` — `ponderMove = null`.
- Поле `bestmove` без секции `ponder` (например, при `mate 1` или `stop` на малой глубине) — `ponderMove = null`.
- Валидация формата хода: `^[a-h][1-8][a-h][1-8][qrbn]?$`. При неожиданном токене строка логируется в diagnostic ring-buffer и считается некорректной (`EngineState.Error` только при серии битых ответов или обрыве канала).

### 5.3. Парсинг `option name ...`

Сложность UCI `option`: имена и строковые значения могут содержать пробелы (`option name Debug Log File type string default <empty>`, `option name Clear Hash type button`, `option name NumaPolicy type string default auto`).

Алгоритм разбора:
1. Требовать префикс `option name `.
2. Найти последнее/структурное вхождение разделителя ` type ` -> слева `name`, справа хвост.
3. Прочитать токен типа: `check | spin | combo | button | string`.
4. Разобрать секции по ключевым словам-маркерам: `default`, `min`, `max`, `var` (для `combo` допускается несколько `var`).
5. Спецзначение `<empty>` в `default` для типа `string` преобразуется в пустую строку `""`.
6. Типизация:
   - `check` -> `default: Boolean` (`"true"` / `"false"`)
   - `spin` -> `default: Int`, `min: Int`, `max: Int` (на 64-битных значениях допускается `Long` при необходимости)
   - `combo` -> `default: String`, `variants: List<String>`
   - `button` -> без значения
   - `string` -> `default: String`

---

## 6. Конечная машина состояний (FSM)

Все переходы выполняются строго в одном последовательном контексте (coroutine single-threaded actor / `Mutex`) — состояние не может измениться между проверкой и записью в `stdin`.

```mermaid
stateDiagram-v2
    [*] --> IDLE

    IDLE --> STARTING: "start()"
    STARTING --> HANDSHAKING: "Process spawned, pipes open"
    STARTING --> ERROR: "IOException / SIGILL on launch"

    HANDSHAKING --> READY: "uciok -> setoption -> isready -> readyok"
    HANDSHAKING --> ERROR: "Timeout / EOF / SIGILL / bad NNUE"

    READY --> SEARCHING: "position + go (non-ponder)"
    READY --> PONDERING: "position + go ponder"
    READY --> HANDSHAKING: "applyOptions() -> isready"
    READY --> TERMINATED: "shutdown() -> quit"

    SEARCHING --> READY: "bestmove received"
    SEARCHING --> STOPPING: "stop() / preempt go()"
    SEARCHING --> ERROR: "EOF / watchdog stall / exit"

    PONDERING --> SEARCHING: "ponderhit()"
    PONDERING --> STOPPING: "stop() / miss ponder"
    PONDERING --> READY: "bestmove received"
    PONDERING --> ERROR: "EOF / exit"

    STOPPING --> READY: "bestmove received"
    STOPPING --> ERROR: "stopTimeoutMs exceeded / EOF"

    ERROR --> RECOVERING: "autoRecover (attempts < max)"
    ERROR --> TERMINATED: "shutdown() or retries exhausted"

    RECOVERING --> STARTING: "Fallback ISA / lower Hash / backoff"
    RECOVERING --> TERMINATED: "shutdown()"

    TERMINATED --> STARTING: "explicit restart()"
    TERMINATED --> [*]
```

---

## 7. Kotlin-контракты модуля `:core:engine`, Watchdog и жизненный цикл Android

### 7.1. Контракты API (`ru.chezok.catchess.core.engine`)

```kotlin
package ru.chezok.catchess.core.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Единый потокобезопасный контракт управления шахматным движком.
 * Все методы сериализуются внутренней FSM; верхние слои не работают с stdin/stdout напрямую.
 */
interface ChessEngine {
    /** Горячий поток текущего состояния FSM. Всегда отражает актуальное состояние. */
    val state: StateFlow<EngineState>

    /** Горячий поток информации о движке и возможностях CPU (доступен после HANDSHAKING). */
    val capabilities: StateFlow<EngineCapabilities?>

    /**
     * Поток строк `info` активного поиска.
     * Рекомендуемая конфигурация: extraBufferCapacity = 128, BufferOverflow.DROP_OLDEST,
     * чтобы медленный UI не блокировал чтение stdout движка.
     */
    val infoFlow: SharedFlow<EngineInfo>

    /** Поток финальных результатов `bestmove` (replay = 0, extraBufferCapacity = 16, SUSPEND). */
    val bestMoveFlow: SharedFlow<BestMoveResult>

    /** Поток служебных сообщений `info string ...` и диагностических событий. */
    val logFlow: SharedFlow<EngineLogEvent>

    /** Запустить процесс движка и выполнить handshake + установку начальных опций. */
    suspend fun start(initialOptions: Map<String, String> = emptyMap()): Result<EngineCapabilities>

    /**
     * Применить пакет UCI-опций и дождаться барьера `isready -> readyok`.
     * Безопасно вызывается только в READY; если идёт поиск, сначала выполняет stop().
     */
    suspend fun applyOptions(options: Map<String, String>): Result<Unit>

    /** Выполнить кнопку UCI (например, `"Clear Hash"`). */
    suspend fun pressButton(optionName: String): Result<Unit>

    /** Отправить `ucinewgame` + барьер `isready -> readyok`. */
    suspend fun newGame(): Result<Unit>

    /**
     * Запустить поиск с автоматическим инкрементом `searchGenerationId`.
     * Возвращает назначенный `generationId`, по которому вызывающий код отфильтровывает устаревшие кадры.
     */
    suspend fun startSearch(position: EnginePosition, params: GoParams): Result<Long>

    /** Уведомить движок о попадании в ponder-ход (PONDERING -> SEARCHING). */
    suspend fun ponderHit(): Result<Unit>

    /**
     * Остановить текущий поиск и дождаться `bestmove` (или принудительного перезапуска по watchdog).
     * Если поиск не активен — no-op (возвращает null).
     */
    suspend fun stop(): BestMoveResult?

    /**
     * Удобный запрос для анализа одной позиции (Game Review, Агент 5):
     * выполняет поиск и возвращает финальный результат со всеми лучшими PV-линиями.
     */
    suspend fun analyzeOnce(position: EnginePosition, params: GoParams): Result<AnalysisSnapshot>

    /** Уменьшить нагрузку / освободить память (например, при ON_STOP / onTrimMemory). */
    suspend fun onMemoryPressure(level: MemoryPressureLevel)

    /** Корректно завершить процесс (`quit` -> waitFor -> destroyForcibly). */
    suspend fun shutdown()
}

enum class Arm64Isa(val binaryName: String, val priority: Int) {
    BASE("libstockfish_base.so", 0),
    DOTPROD("libstockfish_dotprod.so", 1),
    I8MM("libstockfish_i8mm.so", 2),
}

enum class MemoryPressureLevel {
    UI_HIDDEN,
    MODERATE,
    CRITICAL,
}

sealed interface EngineState {
    data object Idle : EngineState
    data class Starting(val isa: Arm64Isa) : EngineState
    data class Handshaking(val isa: Arm64Isa) : EngineState
    data class Ready(val isa: Arm64Isa, val engineName: String) : EngineState
    data class Searching(val generationId: Long, val params: GoParams) : EngineState
    data class Pondering(val generationId: Long, val expectedMove: String?) : EngineState
    data class Stopping(val generationId: Long) : EngineState
    data class Error(
        val code: EngineErrorCode,
        val message: String,
        val exitCode: Int? = null,
        val recoverable: Boolean,
    ) : EngineState
    data class Recovering(val attempt: Int, val nextIsa: Arm64Isa, val reason: EngineErrorCode) : EngineState
    data object Terminated : EngineState
}

enum class EngineErrorCode {
    BINARY_NOT_FOUND,
    NNUE_MISSING_OR_CORRUPT,
    ILLEGAL_INSTRUCTION_SIGILL,
    PROCESS_CRASHED,
    HANDSHAKE_TIMEOUT,
    READY_TIMEOUT,
    STOP_TIMEOUT,
    SEARCH_STALL,
    PIPE_BROKEN,
    OUT_OF_MEMORY,
}

data class EngineCapabilities(
    val engineName: String,
    val engineAuthor: String,
    val activeIsa: Arm64Isa,
    val supportedIsaList: List<Arm64Isa>,
    val hasDotProd: Boolean,
    val hasI8mm: Boolean,
    val cpuCoreCount: Int,
    val totalRamMb: Int,
    val options: Map<String, UciOptionSpec>,
)

sealed interface UciOptionSpec {
    val name: String

    data class Check(override val name: String, val default: Boolean) : UciOptionSpec
    data class Spin(override val name: String, val default: Int, val min: Int, val max: Int) : UciOptionSpec
    data class Combo(
        override val name: String,
        val default: String,
        val variants: List<String>,
    ) : UciOptionSpec
    data class Button(override val name: String) : UciOptionSpec
    data class StringOpt(override val name: String, val default: String) : UciOptionSpec
}

data class EnginePosition(
    val fen: String? = null,
    val moves: List<String> = emptyList(),
) {
    fun toUciCommand(): String {
        val base = if (fen.isNullOrBlank()) "position startpos" else "position fen ${fen.trim()}"
        return if (moves.isEmpty()) base else "$base moves ${moves.joinToString(" ")}"
    }
}

data class GoParams(
    val wtimeMs: Long? = null,
    val btimeMs: Long? = null,
    val wincMs: Long? = null,
    val bincMs: Long? = null,
    val movesToGo: Int? = null,
    val depth: Int? = null,
    val nodes: Long? = null,
    val mate: Int? = null,
    val moveTimeMs: Long? = null,
    val infinite: Boolean = false,
    val ponder: Boolean = false,
    val searchMoves: List<String> = emptyList(),
) {
    init {
        require(depth == null || depth in 1..245) { "depth must be in 1..245" }
        require(nodes == null || nodes >= 1L) { "nodes must be >= 1" }
        require(mate == null || mate >= 1) { "mate must be >= 1" }
        require(moveTimeMs == null || moveTimeMs >= 1L) { "moveTimeMs must be >= 1" }
        require(wtimeMs == null || wtimeMs >= 0L) { "wtimeMs must be >= 0" }
        require(btimeMs == null || btimeMs >= 0L) { "btimeMs must be >= 0" }
        require(wincMs == null || wincMs >= 0L) { "wincMs must be >= 0" }
        require(bincMs == null || bincMs >= 0L) { "bincMs must be >= 0" }
        require(movesToGo == null || movesToGo >= 1) { "movesToGo must be >= 1" }
        require(!(infinite && (moveTimeMs != null || wtimeMs != null || btimeMs != null))) {
            "infinite cannot be combined with time controls"
        }
    }

    fun toUciCommand(): String = buildString {
        append("go")
        if (ponder) append(" ponder")
        wtimeMs?.let { append(" wtime ").append(it) }
        btimeMs?.let { append(" btime ").append(it) }
        wincMs?.let { append(" winc ").append(it) }
        bincMs?.let { append(" binc ").append(it) }
        movesToGo?.let { append(" movestogo ").append(it) }
        depth?.let { append(" depth ").append(it) }
        nodes?.let { append(" nodes ").append(it) }
        mate?.let { append(" mate ").append(it) }
        moveTimeMs?.let { append(" movetime ").append(it) }
        val hasStopCriterion = listOf(wtimeMs, btimeMs, depth, nodes, mate, moveTimeMs).any { it != null }
        if (infinite || !hasStopCriterion) append(" infinite")
        if (searchMoves.isNotEmpty()) {
            append(" searchmoves ")
            append(searchMoves.joinToString(" "))
        }
    }
}

enum class ScoreBound {
    EXACT,
    LOWER,
    UPPER,
}

/**
 * Оценка строго в UCI-перспективе (относительно стороны, чей сейчас ход).
 * Приведение к перспективе белых выполняется в :core:analytics / :core:analysis.
 */
sealed interface EngineScore {
    val bound: ScoreBound

    data class Centipawns(val value: Int, override val bound: ScoreBound = ScoreBound.EXACT) : EngineScore
    data class Mate(val moves: Int, override val bound: ScoreBound = ScoreBound.EXACT) : EngineScore
}

/** Вероятности Win/Draw/Loss в промилле (0..1000) с точки зрения стороны на ходу. */
data class WdlStats(
    val winPermille: Int,
    val drawPermille: Int,
    val lossPermille: Int,
) {
    val totalPermille: Int get() = winPermille + drawPermille + lossPermille
}

data class EngineInfo(
    val generationId: Long,
    val depth: Int? = null,
    val selDepth: Int? = null,
    val multiPv: Int = 1,
    val score: EngineScore? = null,
    val wdl: WdlStats? = null,
    val nodes: Long? = null,
    val nps: Long? = null,
    val hashFullPermille: Int? = null,
    val tbHits: Long? = null,
    val timeMs: Long? = null,
    val currMove: String? = null,
    val currMoveNumber: Int? = null,
    val pv: List<String> = emptyList(),
    val isProgressOnly: Boolean = false,
)

data class BestMoveResult(
    val generationId: Long,
    val bestMove: String?,
    val ponderMove: String?,
    val isNone: Boolean,
)

data class AnalysisSnapshot(
    val generationId: Long,
    val bestMove: BestMoveResult,
    val linesByMultiPv: Map<Int, EngineInfo>,
)

data class EngineLogEvent(
    val source: Source,
    val line: String,
    val timestampMs: Long,
) {
    enum class Source {
        UCI_INFO_STRING,
        STDERR,
        INTERNAL,
    }
}
```

### 7.2. Watchdog-таймеры и стратегия восстановления

| Таймер | Порог | Условие срабатывания | Действие |
|---|---:|---|---|
| `launchTimeoutMs` | 2 000 мс | `STARTING` не завершился (нет PID / открытых потоков) | `ERROR(PROCESS_CRASHED)` -> `RECOVERING` |
| `handshakeTimeoutMs` | 8 000 мс | Не получен `uciok` после `uci` | `destroyForcibly()` -> `RECOVERING` (с проверкой `exitCode == 132` -> fallback ISA) |
| `readyTimeoutMs` | 12 000 мс | Не получен `readyok` после `setoption` (включая загрузку 133 MB NNUE и аллокацию `Hash`) | `destroyForcibly()` -> `RECOVERING` (при повторе — снижение `Hash` в 2 раза, минимум до 16 MB) |
| `stopSoftWarnMs` | 1 500 мс | `STOPPING` не получил `bestmove` | Диагностический лог в `logFlow` |
| `stopHardTimeoutMs` | 3 000 мс | `STOPPING` всё ещё ждёт `bestmove` | `destroyForcibly()` -> `RECOVERING` (после перезапуска — авто-`READY`) |
| `searchStallTimeoutMs` | 30 000 мс | В `SEARCHING` не было ни одной строки `info` или `bestmove` 30 с (активно только если `moveTimeMs != null` или включён анализ, при `threads >= 1`) | Диагностика + принудительный `stop()` / `RECOVERING` |
| `quitGraceMs` | 500 мс + 250 мс | Вызов `shutdown()` | `quit` -> ожидание 500 мс -> `destroy()` -> 250 мс -> `destroyForcibly()` |
| `maxRecoveryAttempts` | 3 | Лимит автовосстановлений подряд на одной ошибке | После 3-й попытки: `ERROR(recoverable = false)` -> `TERMINATED`, уведомление UI |
| `recoveryBackoffMs` | 150 / 400 / 1000 мс | Пауза между попытками `RECOVERING` | Экспоненциальный backoff без блокировки Main Thread |

### 7.3. Реакция на Android Lifecycle и давление памяти

| Событие Android | Поведение `:core:engine` |
|---|---|
| `Lifecycle.Event.ON_STOP` (приложение ушло в фон) | Если не запущен явный фоновый Game Review в `ForegroundService`: выполнить `stop()` (исключить нагрев и расход батареи). Процесс сохраняется в `READY` на 60 с для мгновенного возврата, после чего через отложенную задачу выполняется `shutdown()` (или уменьшение `Hash` до 16 MB). |
| `Lifecycle.Event.ON_START` (возврат на передний план) | Если движок был остановлен по простою — ленивый перезапуск при следующем запросе `startSearch` / `analyzeOnce` (без блокировки отрисовки первого кадра). |
| `onTrimMemory(TRIM_MEMORY_UI_HIDDEN)` | Аналогично `ON_STOP`: остановить активный поиск (`stop()`), освободить ненужный прогрев при следующем пороге. |
| `onTrimMemory(TRIM_MEMORY_BACKGROUND)` / `MODERATE` | Остановить поиск; если движок в `READY` и `Hash > 32 MB`, уменьшить `Hash` до `16 MB` (`setoption name Hash value 16` + `isready`), либо завершить процесс, если экран анализа неактивен. |
| `onTrimMemory(TRIM_MEMORY_RUNNING_LOW / RUNNING_CRITICAL / COMPLETE)` | Немедленный `shutdown()` с `destroyForcibly()` при необходимости — гарантированный возврат 100% нативной памяти (включая NNUE и TT) в систему, чтобы ОС не убила основной процесс приложения (`LMK`). |

Примечание по API 34+: в Android 14+ многие константы `TRIM_MEMORY_RUNNING_*` и `MODERATE`/`COMPLETE` помечены deprecated для сторонних приложений; подписка реализуется через `ComponentCallbacks2.onTrimMemory(level)` с обработкой `TRIM_MEMORY_UI_HIDDEN`, `TRIM_MEMORY_BACKGROUND` и безопасным маппингом legacy-уровней на `MemoryPressureLevel` для совместимости с Android 10–13.

---

## 8. Контракты и открытые зависимости с другими агентами

| Агент | Точка стыка | Зависимость / контракт |
|---|---|---|
| Агент 2 (`Stockfish Tuning & Performance`) | `StockfishProConfig` -> `applyOptions(map)` | Агент 2 читает `EngineCapabilities.options` и `activeIsa`/`cpuCoreCount`/`totalRamMb` для автоподбора `Threads`, `Hash`, `MultiPV`, `Move Overhead`, `NumaPolicy` и пресетов. Нужна фиксация верхних лимитов `Hash` (в т.ч. для безопасного `RECOVERING`). |
| Агент 3 (`Syzygy, Books & Humanized Play`) | `SyzygyPath`, `UCI_LimitStrength`, `UCI_Elo`, `GoParams.nodes` | Агент 3 конфигурирует Syzygy и лимитирование силы через `applyOptions()` и задаёт `nodes`/`depth`/`moveTimeMs` через `GoParams`. Открытый вопрос: единая директория в `filesDir/syzygy/` для `SyzygyPath` и политика проверки доступности `tbhits`. |
| Агент 4 (`Eval, WDL, Accuracy & SEE`) | `EngineScore`, `WdlStats` | `:core:engine` возвращает значения **строго в side-to-move перспективе** (как выдаёт Stockfish). Агент 4 обязан принять на вход `(score, sideToMove)` и единым преобразованием перевести в White-relative. |
| Агент 5 (`Chess Rules & Game Review`) | `EnginePosition`, `analyzeOnce()`, `startSearch()` | Агент 5 формирует `EnginePosition(fen, moves)` (с сохранением истории после последнего необратимого хода для корректного правила 50 ходов и троекратного повторения) и управляет `MultiPV` / `ucinewgame` (без лишнего `Clear Hash` между ходами одной партии). |
| Агент 10 (`System Integrator & CI/CD`) | GitHub Actions ARM64 build + 16 KB check | CI обязан собирать 3 бинарника Stockfish (`base`, `dotprod`, `i8mm`) с NDK r28+, `-DNNUE_EMBEDDING_OFF`, `-Wl,-z,max-page-size=16384`, `libcpudetect.so`, класть NNUE в `assets/nnue/` и валидировать `llvm-objdump -p ... | grep LOAD` (`align 2**14`) + `zipalign -c -P 16`. |

---

## 9. Чеклист готовности к Quality Gate 1 / 2

- [ ] Зафиксирован конкретный tag/commit Stockfish (17 / 17.1 / 18) и SHA-256 его двух `.nnue`-файлов для CI.
- [ ] Подтверждено наличие/отсутствие upstream-таргета `i8mm` в выбранном теге Stockfish; при отсутствии подготовлен минимальный patch или `EXTRACXXFLAGS`.
- [ ] Согласовано размещение `libcpudetect.so` и `libstockfish_{base,dotprod,i8mm}.so` в `:core:engine/src/main/jniLibs/arm64-v8a/`.
- [ ] Согласован формат `EngineScore` (side-to-move perspective) с Агентами 4 и 5.
- [ ] Подготовлен набор JVM unit-тестов парсера UCI на краевые случаи (`score cp -42`, `score mate 0`, `score mate -3`, `lowerbound`/`upperbound`, `wdl 1000 0 0`, пустой `pv`, переполнение `Long` для `nodes`, `bestmove (none)`, `bestmove 0000`, `info string ...`, неизвестные токены, опции с пробелами).
