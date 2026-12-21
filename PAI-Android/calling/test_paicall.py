import unittest
from paicall import make_payload


class PayloadTests(unittest.TestCase):
    def test_payload(self):
        result = make_payload("+15555550100", "Confirm appointment", "assistant", "phone")
        self.assertEqual(result["customer"]["number"], "+15555550100")
        self.assertEqual(result["assistantOverrides"]["variableValues"]["callGoal"], "Confirm appointment")

    def test_invalid_numbers(self):
        for number in ["", "5551234", "+0123456789", "+15555550100,+15555550101"]:
            with self.assertRaises(ValueError):
                make_payload(number, "Hello", "assistant", "phone")

    def test_missing_configuration(self):
        with self.assertRaises(ValueError):
            make_payload("+15555550100", "Hello", "", "phone")


if __name__ == "__main__":
    unittest.main()
