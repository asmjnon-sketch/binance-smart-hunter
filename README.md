# Binance Smart Hunter

A cautious Binance Spot market scanner and paper-trading starter project.

## Current scope
- Scans Binance USDT spot pairs using public market data.
- Calculates EMA, RSI, and recent volume change.
- Ranks possible setups; it does **not** promise profits.
- Paper mode only. No real orders are sent.

## Requirements
- Python 3.10+
- Internet access to Binance public market-data endpoints

## Run locally
```bash
python -m venv .venv
# Windows: .venv\Scripts\activate
# Linux/macOS: source .venv/bin/activate
pip install -r requirements.txt
python -m app
```

## Configuration
Copy `.env.example` to `.env` and adjust values if needed. Public scanning works without API keys.
Never commit `.env`, API keys, or secrets. If API access is added later, use a dedicated key with Spot trading only and withdrawals disabled.

## Safety
This project starts in paper mode and does not place live trades. Crypto assets are volatile; signals can be wrong and losses are possible. Test thoroughly before considering any live-trading integration.
