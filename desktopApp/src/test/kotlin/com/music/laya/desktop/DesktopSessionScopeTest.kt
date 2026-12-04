package com.music.laya.desktop

import kotlin.test.*

class DesktopSessionScopeTest {
    @Test fun missingConfigurationIsUnverifiedNotLogout() {
        assertSame(DesktopYouTubeSession.ScopeResult.Unavailable,
            DesktopYouTubeSession.scopeFromHtml("synthetic", "<html>Temporary failure</html>", "2"))
    }
    @Test fun explicitSignedOutShellRequiresReconnection() {
        assertSame(DesktopYouTubeSession.ScopeResult.SignedOut,
            DesktopYouTubeSession.scopeFromHtml("synthetic", """{"LOGGED_IN": false}""", "0"))
    }
    @Test fun signedInShellUsesSelectedAccountAndFreshScope() {
        val result = DesktopYouTubeSession.scopeFromHtml("synthetic",
            """{"LOGGED_IN":true,"DATASYNC_ID":"fresh||rotating"}""", "2")
        assertIs<DesktopYouTubeSession.ScopeResult.Connected>(result)
        assertEquals("2", result.session.authUser)
        assertEquals("fresh", result.session.dataSyncId)
    }
}
