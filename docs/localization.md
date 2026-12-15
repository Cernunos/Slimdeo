# Localization

English `src/main/resources/i18n/messages.properties` is the canonical string catalog. The desktop supports en, de, fr, it, es, pl, nl, ro, hu, cs, zh-CN and hi. The documentation language does not change application translations.

Copy the English catalog to `messages_<locale>.properties` (e.g. `messages_da.properties`); use UTF-8. Translate values, not keys. Preserve numbered placeholders; reorder them if needed. In parameterized messages use a typographic apostrophe or escape the ASCII apostrophe by doubling it. Run verification and launch a chosen language:

```bash
./mvnw verify
./mvnw javafx:run "-Dapp.args=--language=de"
```

Use `mvnw.cmd` on Windows. The OS display preference initializes the locale; Help → Language changes it after restart; `--language=pl` overrides one invocation. Unsupported catalogues fall back to English; native file selectors follow the OS language. CI checks keys and placeholders against English and package smoke opens catalogs. Verify long labels, keyboard, minimum size and accessibility; Ubuntu package declares Noto fonts for Hindi/Chinese. EXE wizard (FR/EN) and Store listing have separate localization checks. Native ffprobe messages are preserved as technical details while user-facing errors use stable reasons.
