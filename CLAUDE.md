
- **`BypassService` (2026-12-10)**: интерфейс в `lovecore-api`, реализует LoveEssential (`/lea bypass`), потребители зовут `LoveCore.bypassing(player)`. Нет сервиса — `false`:
  отсутствие LoveEssential никогда не снимает ограничение. Бой, авторизацию, защиту территории и бюджеты стабильности bypass не снимает. Соседние плагины пинят `lovecore-api`
  по хешу jitpack: после слияния обновить хеш в их `pom.xml`.

- **Мост к ItemsAdder перепривязывается ещё и по `PluginEnableEvent` (2026-12-17, Soulshale).** `PhysicalEconomy#linkItemsAdder` в `onEnable` запоминает «ItemsAdder нет» навсегда, а повтор жил только на `ServerLoadEvent`, который не каждое ядро доставляет (в логе Soulshale валюта осталась выключенной). Теперь `onPluginEnable` зовёт связывание, когда включается сам ItemsAdder (имя плагина сверяется точно); повторный вызов безопасен. `ItemsAdderLoadDataEvent` не подключали: ему нужна зависимость от API ItemsAdder. На живом Soulshale не проверено.
