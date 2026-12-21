package dev.canvasmirror

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** The connect screen: computers used before, and computers found nearby. */
class ComputersTest : ScreenTest() {
    @Test fun `a remembered computer connects with one tap`() {
        rule.onNodeWithText("记住密码").performClick()
        connect()
        until("first picture") { model.frame != null }
        leave()
        assertTrue(PASSWORD !in preferences().all.toString())
        screenshot("computers")
        rule.onNodeWithText("STUDIO").performClick()
        until("first picture again") { model.frame != null }
    }

    @Test fun `without a kept password the form asks for it`() {
        connect()
        until("first picture") { model.frame != null }
        leave()
        assertEquals(null, model.computers.single().secret)
        rule.onNodeWithText("STUDIO").performClick()
        rule.waitForIdle()
        val fields = rule.onAllNodes(hasSetTextAction())
        fields.assertCountEquals(2)
        fields[0].assertTextContains("127.0.0.1:${photoshop.port}")
        rule.onNodeWithText("返回列表").performClick()
        rule.onNodeWithText("STUDIO").assertExists()
    }

    @Test fun `a password that changed has to be typed again`() {
        connect()
        until("first picture") { model.frame != null }
        leave()
        rule.runOnUiThread {
            model.settings.remember(Computer("127.0.0.1:${photoshop.port}", "STUDIO", Vault.seal("old-password")))
            model.forget(Computer("nowhere", "", null)) // reloads the list
        }
        rule.waitForIdle()
        rule.onNodeWithText("STUDIO").performClick()
        until("refusal") { model.link == Link.Idle(Problem.Refused) }
        rule.onNodeWithText("Photoshop 拒绝了连接,请检查密码。").assertExists()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
    }

    @Test fun `removing takes two taps`() {
        connect()
        until("first picture") { model.frame != null }
        leave()
        search()
        rule.onNodeWithText("移除").performClick()
        assertEquals(1, model.computers.size)
        rule.onNodeWithText("确认移除").performClick()
        rule.waitForIdle()
        assertEquals(0, model.computers.size)
        // It still answers, so it is now a computer like any other found nearby.
        rule.onNodeWithText("附近发现").assertExists()
        rule.onNodeWithText(address).assertExists()
    }

    @Test fun `the list follows computers and reads a single saved address`() {
        preferences().edit().clear().putString("address", " 192.168.1.21 ").putString("password", Vault.seal("kept")).commit()
        val settings = Settings(app)
        assertEquals("192.168.1.21", settings.computers.single().address)
        assertEquals("kept", Vault.open(settings.computers.single().secret!!))

        settings.remember(Computer("192.168.1.21", "WORKSHOP", null))
        settings.remember(Computer("192.168.1.9", "LAPTOP", null))
        // The same computer at a new address replaces its old entry and comes first.
        settings.remember(Computer("192.168.1.20", "WORKSHOP", "secret"))
        assertEquals(listOf("192.168.1.20", "192.168.1.9"), Settings(app).computers.map { it.address })
        assertEquals("secret", Settings(app).computers.first().secret)
        assertEquals(false, preferences().contains("password"))
    }

    @Test fun `searching sends nothing, not even to a computer with a saved password`() {
        rule.onNodeWithText("记住密码").performClick()
        connect()
        until("first picture") { model.frame != null }
        leave()
        findable()
        val messages = photoshop.messages.get()
        val connections = photoshop.connections.get()
        search()
        pump(200)
        assertTrue(photoshop.connections.get() > connections)
        assertEquals(messages, photoshop.messages.get())
        assertTrue(shown("127.0.0.1:${photoshop.port}  有回应"))
        assertEquals(Link.Idle(), model.link)
    }

    @Test fun `a found computer replaces the form and asks for its password in place`() {
        findable()
        search()
        rule.onNodeWithText("附近发现").assertExists()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        screenshot("found")
        rule.onNodeWithText(address).performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        rule.onNode(hasSetTextAction()).assertIsFocused()
        screenshot("found-open")
        pump(200)
        assertEquals(0, photoshop.messages.get())
        rule.onNode(hasSetTextAction()).performTextReplacement(PASSWORD)
        rule.onNodeWithText("连接").performClick()
        until("first picture") { model.frame != null }
        assertEquals(address, model.computers.single().address)
    }

    @Test fun `a wrong password is explained in the card`() {
        findable()
        search()
        rule.onNodeWithText(address).performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("wrong")
        rule.onNodeWithText("连接").performClick()
        until("refusal") { model.link == Link.Idle(Problem.Refused) }
        rule.onNodeWithText("Photoshop 拒绝了连接,请检查密码。").assertExists()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        screenshot("found-refused")
    }

    @Test fun `finding a computer moves nothing while someone types`() {
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("10.0.0.")
        val before = rule.onAllNodes(hasSetTextAction())[0].fetchSemanticsNode().boundsInRoot
        findable()
        search()
        rule.waitForIdle()
        assertEquals(before, rule.onAllNodes(hasSetTextAction())[0].fetchSemanticsNode().boundsInRoot)
        screenshot("found-meanwhile")
        rule.onNodeWithText("发现 1 台电脑,点此查看").performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        // What was typed is still there.
        rule.onNodeWithText("手动输入地址").performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction())[0].assertTextContains("10.0.0.")
    }

    private val hint get() = rule.onNodeWithText("Photoshop 里怎么设置?")
    private fun guide() = rule.onNodeWithContentDescription("编辑 > 首选项 > 增效工具", substring = true)

    @Test fun `the guide opens from the hint, and closes by touch or back`() {
        val before = rule.onNodeWithText(HELP).fetchSemanticsNode().boundsInRoot
        guide().assertDoesNotExist()
        rule.mainClock.autoAdvance = false
        hint.performClick()
        for (step in 1..6) {
            rule.mainClock.advanceTimeBy(48)
            screenshot("guide-$step")
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        screenshot("guide")
        guide().performTouchInput { click() }
        rule.waitForIdle()
        guide().assertDoesNotExist()
        assertEquals(before, rule.onNodeWithText(HELP).fetchSemanticsNode().boundsInRoot)
        hint.performClick()
        guide().assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        guide().assertDoesNotExist()
        assertTrue(!rule.activity.isFinishing)
    }

    @Test fun `found computers wait until the guide is closed`() {
        hint.performClick()
        findable()
        search()
        assertTrue(!shown(address))
        guide().performTouchInput { click() }
        rule.waitForIdle()
        assertTrue(shown(address))
    }

    @Test @Config(qualifiers = SIDEWAYS) fun `the guide sideways`() = photograph("guide-sideways")
    @Test @Config(qualifiers = "zh-w360dp-h560dp-port-xhdpi") fun `the guide on a small screen`() = photograph("guide-small")
    @Test @Config(qualifiers = "zh-w568dp-h320dp-land-xhdpi") fun `the guide on a small screen sideways`() = photograph("guide-small-sideways")
    @Test @Config(qualifiers = "zh-w800dp-h1280dp-port-xhdpi") fun `the guide on a tablet`() = photograph("guide-tablet")

    private fun photograph(name: String) {
        hint.performClick()
        rule.waitForIdle()
        guide().assertIsDisplayed()
        screenshot(name)
    }

    @Test @Config(qualifiers = "en-w411dp-h914dp-port-420dpi") fun `the guide in English`() {
        screenshot("connect-english")
        rule.onNodeWithText("Where is this in Photoshop?").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Edit > Preferences > Plugins", substring = true).assertExists()
        screenshot("guide-english")
    }

    @Test fun `a password typed for one address does not stay for another`() = crowd(2) {
        rule.onNodeWithText("127.0.0.1:${Scanner.port}").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement(PASSWORD)
        rule.onNodeWithText("127.0.0.2:${Scanner.port}").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).assert(hasText(""))
        rule.onNodeWithText("手动输入地址").performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
        for (i in 0..1) rule.onAllNodes(hasSetTextAction())[i].assert(hasText(""))
        screenshot("found-by-hand")
    }

    @Test fun `the page stays as it is for a while, and taps wait for the water`() {
        arrive()
        rule.mainClock.advanceTimeBy(1_500)
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
        assertTrue(!shown(address))
        var frames = 0
        while (!shown(address) && frames++ < 200) rule.mainClock.advanceTimeByFrame()
        for (step in 1..32) {
            rule.mainClock.advanceTimeBy(200)
            screenshot("water-%02d".format(step))
            // The news is still on its way.
            if (step == 5) rule.onNodeWithText(address).performTouchInput { click() }
        }
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onNodeWithText(address).performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        screenshot("water-dry")
    }

    @Test fun `the password can be typed and sent while the water runs out`() {
        findable()
        search()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText(address).performTouchInput { click(centerLeft + Offset(60f, 0f)) }
        for (step in 1..20) {
            rule.mainClock.advanceTimeBy(if (step < 6) 100 else 400)
            screenshot("leak-%02d".format(step))
            if (step == 5) {
                rule.onNode(hasSetTextAction()).assertIsFocused()
                rule.onNode(hasSetTextAction()).performTextReplacement(PASSWORD)
            }
        }
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("连接").performClick()
        until("first picture") { model.frame != null }
    }

    @Test fun `the entrance is shown only once`() {
        findable()
        search()
        Scanner.hosts = { emptySet() }
        search()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
        findable()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { model.search() }
        until("second search") { model.nearby.searched && !model.nearby.searching }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText(address).performTouchInput { click() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
    }

    @Test fun `the instructions stay in place when a computer is found and opened`() {
        fun places() = listOf("在这台设备上看画布", HELP).map { rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        val before = places()
        findable()
        search()
        rule.onNodeWithText("附近发现").assertExists()
        assertEquals(before, places())
        rule.onNodeWithText(address).performClick()
        rule.waitForIdle()
        assertEquals(before, places())
    }

    @Test fun `a card can be opened while its tank is filling`() {
        arrive()
        var frames = 0
        while (!shown(address) && frames++ < 400) rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(2_700) // about a second into the filling
        rule.onNodeWithText(address).performTouchInput { click() }
        rule.mainClock.advanceTimeBy(500)
        assertTrue(shown("远程连接密码"))
        screenshot("opened-early")
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(1)
    }

    @Test fun `many computers are folded`() = crowd(12) {
        rule.onAllNodesWithText("点按,输入 Photoshop 中设置的密码").assertCountEquals(5)
        screenshot("found-many")
        rule.onNodeWithText("显示全部 12 台").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("点按,输入 Photoshop 中设置的密码").assertCountEquals(12)
        rule.onNodeWithText("127.0.0.12:${Scanner.port}").performScrollTo().assertIsDisplayed()
    }

    @Test @Config(qualifiers = SIDEWAYS) fun `found computers sideways`() = crowd(2) {
        rule.onNodeWithText("127.0.0.1:${Scanner.port}").performClick()
        rule.waitForIdle()
        screenshot("found-sideways")
    }

    @Test fun `too many answers are explained and the form stays`() = crowd(40) {
        rule.onNodeWithText("回应的地址过多", substring = true).assertExists()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
    }

    @Test fun `a saved password goes to a new address only after confirming`() {
        rule.runOnUiThread {
            model.settings.remember(Computer("127.0.0.1:9", "STUDIO", Vault.seal(PASSWORD)))
            model.forget(Computer("nowhere", "", null)) // reloads the list
        }
        findable()
        search()
        rule.onNodeWithText("可能是 STUDIO 的新地址").performClick()
        rule.waitForIdle()
        screenshot("moved")
        pump(300)
        assertEquals(0, photoshop.messages.get())
        rule.onNodeWithText("是我的电脑,用已存密码连接").performClick()
        until("first picture") { model.frame != null }
        assertEquals(listOf("127.0.0.1:${photoshop.port}"), model.computers.map { it.address })
    }
}
