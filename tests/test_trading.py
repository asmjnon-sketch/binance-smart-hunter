import unittest
from app.trading import PaperBroker


class PaperBrokerTests(unittest.TestCase):
    def setUp(self):
        self.broker = PaperBroker()
        self.kwargs = dict(
            symbol="BTCUSDT", entry_price="100", amount_usdt="25",
            stop_loss="95", take_profit_1="105",
            take_profit_2="110", take_profit_3="115"
        )

    def test_requires_approval_and_only_simulates(self):
        proposal = self.broker.propose(**self.kwargs)
        self.assertEqual(proposal["status"], "awaiting_approval")
        self.assertEqual(proposal["amount_usdt"], "25")
        approved = self.broker.approve(proposal["id"])
        self.assertEqual(approved["status"], "paper_open")
        self.assertEqual(approved["mode"], "paper")

    def test_rejects_out_of_range_amount(self):
        with self.assertRaises(ValueError):
            self.broker.propose(**{**self.kwargs, "amount_usdt": "2"})

    def test_rejects_invalid_price_order(self):
        with self.assertRaises(ValueError):
            self.broker.propose(**{**self.kwargs, "stop_loss": "101"})

    def test_prevents_double_approval(self):
        proposal = self.broker.propose(**self.kwargs)
        self.broker.approve(proposal["id"])
        with self.assertRaises(ValueError):
            self.broker.approve(proposal["id"])


if __name__ == "__main__":
    unittest.main()
