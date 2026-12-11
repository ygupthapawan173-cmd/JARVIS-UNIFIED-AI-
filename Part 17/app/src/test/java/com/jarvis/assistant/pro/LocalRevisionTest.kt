package com.jarvis.assistant.pro

import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class LocalRevisionTest {
    @Test fun validOfflineSkill() {
        assertNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_skill","name":"Skill","category":"skills","instructions":"Summarize text"}"""))
    }

    @Test fun validOfflineApp() {
        assertNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_app","name":"App","category":"apps","html":"<html><body>Hello</body></html>"}"""))
    }

    @Test fun rejectsPathTraversalAndEmptyApps() {
        assertNotNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"../other","name":"App","category":"apps","html":"Hello"}"""))
        assertNotNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_app","name":"App","category":"apps","instructions":"Nothing"}"""))
    }

    @Test fun rejectsToolsAndPcScripts() {
        assertNotNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_skill","name":"Skill","category":"skills","instructions":"Test","tools":[]}"""))
        assertNotNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_skill","name":"Skill","category":"skills","instructions":"Test","python":"print(1)"}"""))
    }
}
