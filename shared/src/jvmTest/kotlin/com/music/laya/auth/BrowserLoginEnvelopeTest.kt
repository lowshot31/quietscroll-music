package com.music.laya.auth

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

class BrowserLoginEnvelopeTest {
    private val fixture = listOf(File("../browser-extension/test/fixture.json"), File("browser-extension/test/fixture.json"))
        .first { it.exists() }.readText().let { Json.parseToJsonElement(it).jsonObject }
    private val pair = fixture.getValue("pair").jsonObject
    private val ticket = BrowserLoginEnvelope.Ticket(pair.getValue("key").jsonPrimitive.content,
        pair.getValue("state").jsonPrimitive.content, BrowserLoginEnvelope.Service.youtube,
        BrowserLoginEnvelope.Destination.music, pair.getValue("expires").jsonPrimitive.long)
    private val callback = fixture.getValue("callback").jsonPrimitive.content
    private val now = fixture.getValue("now").jsonPrimitive.long

    @Test fun decryptsTheBrowserWebCryptoFixture() {
        val cookies = BrowserLoginEnvelope.decrypt(callback, ticket, now)
        assertEquals("SAPISID", cookies.single().name)
        assertEquals("synthetic-test-only-not-an-account", cookies.single().value)
    }
    @Test fun rejectsWrongScopeStateExpiryAndCiphertext() {
        assertFails { BrowserLoginEnvelope.decrypt(callback, ticket.copy(service=BrowserLoginEnvelope.Service.instagram), now) }
        assertFails { BrowserLoginEnvelope.decrypt(callback, ticket.copy(state="A".repeat(32)), now) }
        assertFails { BrowserLoginEnvelope.decrypt(callback, ticket, ticket.expires) }
        assertFails { BrowserLoginEnvelope.decrypt(callback.replace("browser-login?", "browser-login.evil?"), ticket, now) }
        assertFails { BrowserLoginEnvelope.decrypt(callback + "&v=1", ticket, now) }
        val altered = callback.dropLast(5) + (if (callback[callback.length-5] == 'A') 'B' else 'A') + callback.takeLast(4)
        assertFails { BrowserLoginEnvelope.decrypt(altered, ticket, now) }
    }
    @Test fun rejectsInvalidCookiesEvenWhenTheEncryptedEnvelopeIsAuthentic() {
        for (bad in fixture.getValue("badCallbacks").jsonArray) {
            assertFails { BrowserLoginEnvelope.decrypt(bad.jsonPrimitive.content, ticket, now) }
        }
    }
    @Test fun validHandoffsAreConsumedOnceAndInvalidOnesPreserveTheRequest() {
        var stored: BrowserLoginEnvelope.Ticket? = ticket
        val inbox = BrowserLoginEnvelope.Inbox({stored}, {stored=null})
        assertFails { inbox.receive(callback.replace("v=1", "v=2"),now) }
        assertNotNull(stored)
        assertEquals(1,inbox.receive(callback,now).cookies.size)
        assertFails { inbox.receive(callback,now) }
    }
}
