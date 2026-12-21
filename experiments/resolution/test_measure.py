import unittest
from measure import parse, summarize, seconds


class MeasurementTest(unittest.TestCase):
    def test_units_and_missing_evidence(self):
        raw = """PID TIME RSS NAME
1 00:00:06 2048 com.onyx.perfmonitor
2 00:00:12 4096 /system/bin/surfaceflinger
3 00:00:00 1024 onyx_root_helper
  Charge counter: 4200000
  USB powered: false
  status: 3
"""
        first = parse(raw, "root")
        second = parse(raw.replace("06 ", "12 ").replace("4200000", "4190000"), "root")
        run = summarize([(0, *first), (60, *second)], "root")
        self.assertEqual(10, run["app_cpu_pct_one_core"])
        self.assertEqual(2, run["app_median_rss_MiB"])
        self.assertEqual(4, run["sf_median_rss_MiB"])
        self.assertEqual(1, run["helper_median_rss_MiB"])
        self.assertEqual(600, run["device_mAh_per_h"])
        self.assertIsNone(parse(raw.replace("false", "true"), "root")[1])
        restart = parse(raw.replace("1 00:", "5 00:"), "root")
        run = summarize([(0, *first), (60, *restart)], "root")
        self.assertIsNone(run["app_cpu_pct_one_core"])
        self.assertIsNone(run["device_mAh_per_h"])
        self.assertEqual(86464, seconds("1-00:01:04"))


if __name__ == "__main__":
    unittest.main()
