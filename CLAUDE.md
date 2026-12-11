
- **`BypassService` (2026-12-10)**: интерфейс в `lovecore-api`, реализует LoveEssential (`/lea bypass`), потребители зовут `LoveCore.bypassing(player)`. Нет сервиса — `false`:
  отсутствие LoveEssential никогда не снимает ограничение. Бой, авторизацию, защиту территории и бюджеты стабильности bypass не снимает. Соседние плагины пинят `lovecore-api`
  по хешу jitpack: после слияния обновить хеш в их `pom.xml`.
