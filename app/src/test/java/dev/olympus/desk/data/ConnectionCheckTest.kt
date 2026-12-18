package dev.olympus.desk.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionCheckTest {
    @Test fun acceptsAPlainHttpsOrigin() {
        assertEquals("https://olympus.example.com", ConnectionCheck.normalize(" https://olympus.example.com/ "))
        assertEquals("https://olympus.example.com:8443", ConnectionCheck.normalize("https://olympus.example.com:8443"))
    }

    @Test fun rejectsAnythingElse() {
        for (bad in listOf("", "olympus.example.com", "http://olympus.example.com", "https://user@olympus.example.com",
            "https://olympus.example.com/v1", "https://olympus.example.com/?token=x", "https://olympus.example.com/#x")) {
            assertNull(bad, ConnectionCheck.normalize(bad))
        }
    }

    @Test fun badAddressNeverMakesARequest() {
        assertEquals(ConnectionCheck.BadAddress, ConnectionCheck.run("http://olympus.example.com", "x".repeat(32)))
    }
}
