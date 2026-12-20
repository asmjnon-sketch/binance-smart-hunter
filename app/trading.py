"""Safe paper-trading primitives. No live Binance order submission is implemented."""
from dataclasses import dataclass, asdict
from decimal import Decimal, InvalidOperation
from threading import RLock
from uuid import uuid4


@dataclass(frozen=True)
class TradeProposal:
    symbol: str
    entry_price: Decimal
    amount_usdt: Decimal
    stop_loss: Decimal
    take_profit_1: Decimal
    take_profit_2: Decimal
    take_profit_3: Decimal


class PaperBroker:
    """In-memory simulator requiring explicit approval for every proposal."""

    def __init__(self, min_amount=Decimal("5"), max_amount=Decimal("100000")):
        self.min_amount = Decimal(min_amount)
        self.max_amount = Decimal(max_amount)
        self._trades = {}
        self._lock = RLock()

    def propose(self, *, symbol, entry_price, amount_usdt, stop_loss,
                take_profit_1, take_profit_2, take_profit_3):
        try:
            values = [Decimal(str(v)) for v in (
                entry_price, amount_usdt, stop_loss,
                take_profit_1, take_profit_2, take_profit_3
            )]
        except (InvalidOperation, ValueError):
            raise ValueError("All prices and amount must be valid numbers")
        entry, amount, stop, tp1, tp2, tp3 = values
        symbol = str(symbol).upper().strip()
        if not symbol.endswith("USDT") or len(symbol) < 6:
            raise ValueError("Only USDT spot symbols are supported")
        if any(v <= 0 for v in values):
            raise ValueError("Prices and amount must be positive")
        if not self.min_amount <= amount <= self.max_amount:
            raise ValueError("Trade amount is outside configured limits")
        if not (stop < entry < tp1 < tp2 < tp3):
            raise ValueError("Expected stop < entry < TP1 < TP2 < TP3")
        proposal = TradeProposal(symbol, entry, amount, stop, tp1, tp2, tp3)
        trade_id = str(uuid4())
        with self._lock:
            self._trades[trade_id] = {
                "id": trade_id, "proposal": proposal,
                "status": "awaiting_approval", "quantity": amount / entry
            }
        return self.get(trade_id)

    def approve(self, trade_id):
        with self._lock:
            trade = self._trades.get(trade_id)
            if trade is None:
                raise KeyError("Trade proposal not found")
            if trade["status"] != "awaiting_approval":
                raise ValueError("Proposal has already been handled")
            # Simulation only: no network request and no real order.
            trade["status"] = "paper_open"
            return self.get(trade_id)

    def reject(self, trade_id):
        with self._lock:
            trade = self._trades.get(trade_id)
            if trade is None:
                raise KeyError("Trade proposal not found")
            if trade["status"] != "awaiting_approval":
                raise ValueError("Proposal has already been handled")
            trade["status"] = "rejected"
            return self.get(trade_id)

    def get(self, trade_id):
        with self._lock:
            trade = self._trades[trade_id]
            proposal = asdict(trade["proposal"])
            return {
                "id": trade["id"],
                "symbol": proposal["symbol"],
                "entry_price": str(proposal["entry_price"]),
                "amount_usdt": str(proposal["amount_usdt"]),
                "quantity_estimate": str(trade["quantity"]),
                "stop_loss": str(proposal["stop_loss"]),
                "take_profit": [str(proposal["take_profit_1"]),
                                str(proposal["take_profit_2"]),
                                str(proposal["take_profit_3"])],
                "status": trade["status"],
                "mode": "paper"
            }
