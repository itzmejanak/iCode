package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PlainCommandTest {
    @Test fun `a command handed to a shell whole is told as its own words`() {
        mapOf(
            "/bin/bash -lc 'sleep 5 && echo hello'" to "sleep 5 && echo hello",
            "/usr/bin/zsh -lc date" to "date",
            "bash -lc sleep 5 && echo hi" to "sleep 5 && echo hi",
            "sh -c \"echo 'a b' \\\"c\\\" \\\$HOME\"" to "echo 'a b' \"c\" \$HOME",
            "/bin/bash -lc 'echo '\"'\"'a b'\"'\"''" to "echo 'a b'",
            "/bin/bash -lc 'cat <<E\nx\nE'" to "cat <<E\nx\nE",
        ).forEach { (given, plain) -> assertEquals(plain, plainCommand(given)) }
    }

    @Test fun `every other command stays as it is`() {
        listOf("make test", "bash build.sh", "bash -c 'a' && rm b", "bash -c 'a' b", "bash -c 'open", "bash -c", "cd /x && bash -c 'a'", "")
            .forEach { assertEquals(it, plainCommand(it)) }
    }
}
