import unittest

from app.paper_trader import Bar, backtest, ema


class PaperTraderTests(unittest.TestCase):
    def test_ema_returns_expected_length_and_first_value(self):
        values = ema([10, 11, 12], 2)
        self.assertEqual(len(values), 3)
        self.assertEqual(values[0], 10)

    def test_empty_data_has_no_trades_and_preserves_equity(self):
        result = backtest([])
        self.assertEqual(result.ending_equity, 100)
        self.assertEqual(result.trades, ())

    def test_fees_and_execution_costs_are_applied(self):
        bars = [
            Bar(i, p, p * 1.002, p * 0.998, p, 1000)
            for i, p in enumerate([10, 9, 8, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30])
        ]
        result = backtest(bars, fast_period=2, slow_period=4)
        for trade in result.trades:
            self.assertGreater(trade.fees, 0)
        self.assertLessEqual(result.ending_equity, 100 + sum(max(t.gross_pnl, 0) for t in result.trades))

    def test_position_notional_is_limited_by_equity_fraction(self):
        bars = [
            Bar(i, p, p * 1.03, p * 0.97, p, 1000)
            for i, p in enumerate([10, 9, 8, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27])
        ]
        result = backtest(bars, fast_period=2, slow_period=4)
        for trade in result.trades:
            self.assertLessEqual(trade.quantity * trade.entry_price, 20.01)


if __name__ == "__main__":
    unittest.main()
