# Market Hours

Android app for a G10 forex and index CFD trader: which sessions and markets are open right now, an economic calendar with bank holidays, and alerts you choose.

- **Sessions tab:** Sydney, Tokyo (Asian), Frankfurt, London and New York, with a 24-hour timeline, overlaps, and each session's status. Hours are in each centre's local time (so they follow its daylight saving) and can be changed in Settings.
- **Indices tab:** the 12 indices of IndexMomentumMatrix (US500, NAS100, US30, US2000, GER40, UK100, EU50, FRA40, E35, JP225, HK50, AUS200). For each: whether the **cash market** is open, and whether the **futures market** its CFD price follows outside cash hours is open (CME, Eurex, ICE, Euronext, MEFF, HKFE, ASX 24), with lunch breaks, holidays and early closes.
- **Indices on or off:** Settings → Indices switches the whole section off (tab, widget and notification lines, calendar closures, index alerts) for forex-only use.
- **Swipe** left or right anywhere to move between tabs.
- **Calendar tab:** ForexFactory's week of releases (forecast and previous), every G10 bank holiday, index market closures, and the Norges Bank / Riksbank rate decisions. Filter by currency and impact.
- **Alerts:** every session open/close, every index cash/futures open/close and every release (by impact, or one by one) cycles 🔕 nothing → 🔔 notification → ⏰ alarm, a chosen number of minutes before. Alarms ring at alarm volume, even on silent, until stopped.
- **Morning summary** (7:00 by default): today's bank holidays, market closures and high-impact news.
- **Quiet hours** (22:00–07:00 by default, phone's clock): alerts arrive silently.
- **Home-screen widget** and an **always-on notification**, both optional.
- Times on the phone's clock, or on the MT5 broker clock (New York close, GMT+2/+3).

## Where the data comes from

| What | Source |
|---|---|
| Releases (USD, EUR, GBP, JPY, AUD, NZD, CAD, CHF, CNY, global) | ForexFactory's free weekly export, `https://nfs.faireconomy.media/ff_calendar_thisweek.json`, refreshed every 3 hours. One week at a time, Sunday to Saturday. |
| NOK and SEK | Only the Norges Bank and Riksbank rate decisions, built in (`CentralBanks` in `Calendar.kt`) up to June 2027. Add new dates there when the banks publish them. |
| Bank holidays (all 10 G10 currencies) | Worked out from each country's rules (`BankHolidays` in `Holidays.kt`). New Zealand's Matariki dates are listed to 2032. |
| Exchange holidays and early closes | Worked out from each exchange's rules (`ExchangeHolidays`). Hong Kong's lunar holidays are listed for 2026–2027 from gov.hk; add each new year when it is gazetted (usually in May). |
| Futures hours | Exchange specifications, checked against the hours Fusion's index CFDs actually quoted in 2025–2026 (E35 uses Fusion's 08:00–20:00, not MEFF's 22:00; JP225 follows the CME Nikkei future). |

## Install

Download the latest APK on your phone:

https://github.com/galibuddinahmed-create/market-hours/releases/latest/download/Market-Hours.apk

Open the downloaded file to install it. If asked, allow installing apps from your browser or file manager.

## How it's built

GitHub Actions runs the unit tests, builds and signs the APK on every push to `main`, and publishes it on the Releases page. The workflow needs four repository secrets (the same signing key as the other apps):

- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`
