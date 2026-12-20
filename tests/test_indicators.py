import unittest

from app.__main__ import ema, rsi


class IndicatorTests(unittest.TestCase):
    def test_ema_returns_average_when_input_is_shorter_than_period(self):
        self.assertEqual(ema([2.0, 4.0], 9), 3.0)

    def test_ema_of_constant_series_is_constant(self):
        self.assertAlmostEqual(ema([7.0] * 30, 9), 7.0)

    def test_rsi_is_50_for_flat_market(self):
        self.assertAlmostEqual(rsi([10.0] * 20), 50.0)

    def test_rsi_is_100_for_only_gains(self):
        self.assertAlmostEqual(rsi([float(i) for i in range(20)]), 100.0)

    def test_rsi_is_zero_for_only_losses(self):
        self.assertAlmostEqual(rsi([float(20 - i) for i in range(20)]), 0.0)


if __name__ == "__main__":
    unittest.main()
