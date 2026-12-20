"""Conservative paper-trading simulator; never submits live orders."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Iterable, Sequence


@dataclass(frozen=True)
class Bar:
    timestamp: int
    open: float
    high: float
    low: float
    close: float
    volume: float


@dataclass(frozen=True)
class Trade:
    entry_time: int
    exit_time: int
    entry_price: float
    exit_price: float
    quantity: float
    gross_pnl: float
    fees: float
    net_pnl: float
    reason: str


@dataclass(frozen=True)
class BacktestResult:
    starting_equity: float
    ending_equity: float
    trades: tuple[Trade, ...]
    max_drawdown_pct: float

    @property
    def net_return_pct(self) -> float:
        if self.starting_equity <= 0:
            return 0.0
        return (self.ending_equity / self.starting_equity - 1.0) * 100.0

    @property
    def win_rate_pct(self) -> float:
        if not self.trades:
            return 0.0
        return sum(t.net_pnl > 0 for t in self.trades) / len(self.trades) * 100.0


def ema(values: Sequence[float], period: int) -> list[float]:
    if period < 1:
        raise ValueError("period must be positive")
    if not values:
        return []
    alpha = 2.0 / (period + 1.0)
    out = [float(values[0])]
    for value in values[1:]:
        out.append(alpha * float(value) + (1.0 - alpha) * out[-1])
    return out


def backtest(
    bars: Iterable[Bar],
    *,
    starting_equity: float = 100.0,
    max_trade_fraction: float = 0.20,
    fee_rate: float = 0.001,
    half_spread_bps: float = 2.0,
    slippage_bps: float = 3.0,
    stop_pct: float = 0.008,
    target_pct: float = 0.012,
    fast_period: int = 9,
    slow_period: int = 21,
) -> BacktestResult:
    """EMA-crossover paper backtest with fees, spread and adverse slippage.

    Signals use completed bars only and execute at the next bar's open.
    If stop and target are both touched in one bar, stop is assumed first.
    One spot position at a time; no leverage, shorting or borrowed funds.
    """
    data = list(bars)
    if starting_equity <= 0 or not 0 < max_trade_fraction <= 1:
        raise ValueError("invalid equity or trade fraction")
    if not 0 <= fee_rate < 1 or min(half_spread_bps, slippage_bps) < 0:
        raise ValueError("invalid costs")
    if not 0 < stop_pct < 1 or not 0 < target_pct < 1:
        raise ValueError("invalid stop/target")
    if fast_period < 1 or slow_period <= fast_period:
        raise ValueError("slow_period must exceed fast_period")
    for bar in data:
        if min(bar.open, bar.high, bar.low, bar.close) <= 0:
            raise ValueError("prices must be positive")
        if bar.high < max(bar.open, bar.close, bar.low) or bar.low > min(bar.open, bar.close, bar.high):
            raise ValueError("invalid OHLC bar")

    closes = [b.close for b in data]
    fast, slow = ema(closes, fast_period), ema(closes, slow_period)
    cost_rate = (half_spread_bps + slippage_bps) / 10_000.0
    equity = float(starting_equity)
    peak = equity
    max_dd = 0.0
    position = None
    trades: list[Trade] = []

    for i in range(1, len(data)):
        bar, prev = data[i], data[i - 1]
        cross_up = fast[i - 1] <= slow[i - 1] and fast[i] > slow[i]
        cross_down = fast[i - 1] >= slow[i - 1] and fast[i] < slow[i]

        if position is not None:
            stop, target = position["stop"], position["target"]
            hit_stop = bar.low <= stop
            hit_target = bar.high >= target
            if hit_stop or hit_target or cross_down:
                if hit_stop:
                    raw_exit, reason = min(bar.open, stop), "stop"
                elif hit_target:
                    raw_exit, reason = max(bar.open, target), "target"
                else:
                    raw_exit, reason = bar.open, "signal"
                exit_price = raw_exit * (1.0 - cost_rate)
                gross = (exit_price - position["entry_price"]) * position["qty"]
                exit_fee = exit_price * position["qty"] * fee_rate
                net = gross - position["entry_fee"] - exit_fee
                equity += gross - exit_fee
                trades.append(Trade(
                    position["time"], bar.timestamp, position["entry_price"],
                    exit_price, position["qty"], gross,
                    position["entry_fee"] + exit_fee, net, reason
                ))
                position = None

        if position is None and cross_up and i + 1 < len(data):
            # Entry is deferred to the next bar open to avoid same-bar look-ahead.
            nxt = data[i + 1]
            raw_entry = nxt.open
            entry_price = raw_entry * (1.0 + cost_rate)
            notional = min(equity * max_trade_fraction, equity)
            qty = notional / entry_price
            entry_fee = notional * fee_rate
            equity -= entry_fee
            position = {
                "time": nxt.timestamp,
                "entry_price": entry_price,
                "qty": qty,
                "entry_fee": entry_fee,
                "stop": entry_price * (1.0 - stop_pct),
                "target": entry_price * (1.0 + target_pct),
            }

        peak = max(peak, equity)
        if peak > 0:
            max_dd = max(max_dd, (peak - equity) / peak * 100.0)

    # Close any remaining position at the final close with adverse costs.
    if position is not None and data:
        last = data[-1]
        exit_price = last.close * (1.0 - cost_rate)
        gross = (exit_price - position["entry_price"]) * position["qty"]
        exit_fee = exit_price * position["qty"] * fee_rate
        net = gross - position["entry_fee"] - exit_fee
        equity += gross - exit_fee
        trades.append(Trade(
            position["time"], last.timestamp, position["entry_price"],
            exit_price, position["qty"], gross,
            position["entry_fee"] + exit_fee, net, "end_of_test"
        ))

    return BacktestResult(float(starting_equity), equity, tuple(trades), max_dd)
