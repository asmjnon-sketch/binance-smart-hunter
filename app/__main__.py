"""Public-data Binance Spot scanner. Paper signals only; no order execution."""
from __future__ import annotations

import os
import time
from dataclasses import dataclass

import requests
from dotenv import load_dotenv

BASE_URL = "https://api.binance.com"
SESSION = requests.Session()
SESSION.headers.update({"User-Agent": "BinanceSmartHunter/0.1"})


@dataclass
class Signal:
    symbol: str
    price: float
    rsi: float
    ema_fast: float
    ema_slow: float
    change_24h: float
    volume_quote: float
    score: int
    note: str


def get_json(path: str, params: dict | None = None):
    response = SESSION.get(f"{BASE_URL}{path}", params=params, timeout=15)
    response.raise_for_status()
    return response.json()


def ema(values: list[float], period: int) -> float:
    if len(values) < period:
        return sum(values) / max(len(values), 1)
    alpha = 2 / (period + 1)
    result = sum(values[:period]) / period
    for value in values[period:]:
        result = alpha * value + (1 - alpha) * result
    return result


def rsi(values: list[float], period: int = 14) -> float:
    changes = [b - a for a, b in zip(values, values[1:])]
    recent = changes[-period:]
    gains = sum(max(x, 0) for x in recent) / period
    losses = sum(max(-x, 0) for x in recent) / period
    if losses == 0:
        return 100.0 if gains else 50.0
    relative_strength = gains / losses
    return 100 - 100 / (1 + relative_strength)


def get_symbols(limit: int) -> list[str]:
    data = get_json("/api/v3/ticker/24hr")
    eligible = [
        item for item in data
        if item["symbol"].endswith("USDT")
        and not any(tag in item["symbol"] for tag in ("UPUSDT", "DOWNUSDT", "BULLUSDT", "BEARUSDT"))
    ]
    eligible.sort(key=lambda item: float(item.get("quoteVolume", 0)), reverse=True)
    return [item["symbol"] for item in eligible[:limit]]


def analyze(symbol: str, ticker: dict, interval: str, limit: int) -> Signal | None:
    candles = get_json("/api/v3/klines", {
        "symbol": symbol, "interval": interval, "limit": limit
    })
    closes = [float(row[4]) for row in candles[:-1]]  # ignore still-forming candle
    if len(closes) < 30:
        return None

    fast = ema(closes, 9)
    slow = ema(closes, 21)
    current_rsi = rsi(closes)
    price = closes[-1]
    change = float(ticker.get("priceChangePercent", 0))
    quote_volume = float(ticker.get("quoteVolume", 0))

    score = 0
    reasons = []
    if fast > slow:
        score += 2
        reasons.append("EMA9 فوق EMA21")
    if 45 <= current_rsi <= 65:
        score += 1
        reasons.append("RSI ضمن نطاق إيجابي معتدل")
    if change > 0:
        score += 1
        reasons.append("تغير 24 ساعة موجب")
    if quote_volume > 5_000_000:
        score += 1
        reasons.append("سيولة مرتفعة")

    return Signal(symbol, price, current_rsi, fast, slow, change, quote_volume,
                  score, "؛ ".join(reasons) or "لا توجد شروط إيجابية كافية")


def main() -> None:
    load_dotenv()
    quote = os.getenv("QUOTE_ASSET", "USDT").upper()
    if quote != "USDT":
        print("حالياً يدعم هذا الإصدار أزواج USDT فقط.")
        return
    top = max(5, min(int(os.getenv("TOP_SYMBOLS", "30")), 100))
    interval = os.getenv("KLINE_INTERVAL", "1h")
    limit = max(50, min(int(os.getenv("KLINE_LIMIT", "100")), 500))
    delay = max(30, int(os.getenv("SCAN_SECONDS", "60")))

    print("Binance Smart Hunter — ماسح السوق / وضع تجريبي فقط")
    print("لن يتم إرسال أي أوامر شراء أو بيع.")
    while True:
        try:
            tickers = get_json("/api/v3/ticker/24hr")
            by_symbol = {item["symbol"]: item for item in tickers}
            symbols = get_symbols(top)
            results = []
            for symbol in symbols:
                try:
                    result = analyze(symbol, by_symbol[symbol], interval, limit)
                    if result:
                        results.append(result)
                except requests.RequestException as exc:
                    print(f"تعذر تحليل {symbol}: {exc}")
                time.sleep(0.15)

            results.sort(key=lambda item: item.score, reverse=True)
            print("\n" + "=" * 72)
            print(time.strftime("%Y-%m-%d %H:%M:%S"))
            for item in results[:10]:
                print(
                    f"{item.symbol:12} السعر={item.price:.8g} "
                    f"RSI={item.rsi:5.1f} التغير24س={item.change_24h:+.2f}% "
                    f"التقييم={item.score}/5 | {item.note}"
                )
            print("تنبيه: هذه مؤشرات آلية وليست توصية أو ضمان ربح.")
        except (requests.RequestException, ValueError) as exc:
            print(f"خطأ أثناء جلب بيانات Binance: {exc}")
        time.sleep(delay)


if __name__ == "__main__":
    main()
