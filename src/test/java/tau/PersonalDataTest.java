package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Personal data is recognised by its form and, where it has one, its
 * checksum: each detector stops its own samples, and a set of ordinary
 * sentences, numbers, dates, prices and order ids passes untouched. Every
 * sample is a published test value or made up to pass the check.
 */
class PersonalDataTest {

	private static void stops(String kind, String text) {
		PersonalData.Found f = PersonalData.find(text);
		assertNotNull(f, "should stop: " + text);
		assertEquals(kind, f.kind(), text);
	}

	@Test
	void cardNumbersPassingLuhn() {
		for (String card : List.of("4111111111111111", "4111 1111 1111 1111", "4111-1111-1111-1111",
				"5555555555554444", "378282246310005", "6011111111111117", "2223003122003222")) {
			stops("a card number", "my card is " + card + " thanks");
		}
		stops("a card number", "4111 1111 1111 1111 12 27 123");
		stops("a card number", "card 5555 5555 5555 4444 exp 12/27 cvv 123");
		assertNull(PersonalData.find("4111111111111112"), "fails Luhn");
		assertNull(PersonalData.find("4111 1111-1111 1111"), "mixed separators");
		assertNull(PersonalData.find("0000000000000000"), "one digit repeated");
		assertNull(PersonalData.find("9111111111111111"), "no card starts with 9");
	}

	@Test
	void ibansPassingTheirCheck() {
		stops("a bank account number (IBAN)", "pay GB82 WEST 1234 5698 7654 32 please");
		stops("a bank account number (IBAN)", "DE89370400440532013000");
		assertEquals("GB82 WEST 1234 5698 7654 32",
			PersonalData.find("GB82 WEST 1234 5698 7654 32 NWBK GB2L").text(), "followed by its BIC");
		assertNull(PersonalData.find("GB82 WEST 1234 5698 7654 33"), "wrong check");
		assertNull(PersonalData.find("GB82WEST123456987654"), "wrong length for the country");
		assertNull(PersonalData.find("ZZ82WEST12345698765432"), "no such country");
	}

	@Test
	void nricAndFinWithTheirCheckLetter() {
		stops("an NRIC or FIN number", "my NRIC is S1234567D");
		stops("an NRIC or FIN number", "T0123456G");
		stops("an NRIC or FIN number", "F1234567N");
		assertNull(PersonalData.find("S1234567A"), "wrong check letter");
		assertNull(PersonalData.find("X1234567D"), "no such series");
	}

	@Test
	void ssnInItsWrittenForm() {
		stops("a social security number", "SSN 536-22-1234");
		for (String not : List.of("000-12-3456", "666-12-3456", "900-12-3456", "536-00-1234", "536-22-0000",
				"123-45-6789", "078-05-1120", "536221234", "2024-12-1234")) {
			assertNull(PersonalData.find(not), not);
		}
	}

	@Test
	void ukNationalInsuranceNumbers() {
		stops("a National Insurance number", "NI number AB123456C");
		stops("a National Insurance number", "AB 12 34 56 C");
		for (String not : List.of("GB123456A", "QQ123456C", "AB123456E", "ab123456c", "DA123456A")) {
			assertNull(PersonalData.find(not), not);
		}
	}

	@Test
	void ordinaryTextIsNeverStopped() {
		for (String text : List.of(
				"summarise my notes from Tuesday",
				"the meeting is on 2026-12-11 at 14:30",
				"it costs £1,299.99 or $1499 with tax",
				"order #A1B2C3D4E5 shipped, tracking 1Z999AA10123456784",
				"call me on +44 20 7946 0958 or 020 7946 0958",
				"invoice INV-2026-000123 for 12 345 678 units",
				"commit 3f9a2b7c1d4e and issue #4821",
				"version 1.0.0, build 20261211.1432",
				"ISBN 978-0-306-40615-7 and order 1234567890123",
				"the population was 8 336 817 in 2019",
				"room 42, flat 7, postcode SW1A 1AA",
				"UUID 123e4567-e89b-12d3-a456-426614174000",
				"pi is 3.14159265358979323846",
				"AB12CDEF34 is my booking reference",
				"see section 12-34-5678 of the manual")) {
			assertNull(PersonalData.find(text), text);
		}
	}
}
