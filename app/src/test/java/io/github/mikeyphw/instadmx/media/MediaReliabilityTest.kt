package io.github.mikeyphw.instadmx.media

import org.junit.Test

class MediaReliabilityTest {
    @Test fun repositoryDownloadReliability() {
        check(runDownloadReliabilityChecks() == 5)
    }

    @Test fun cacheAndExportReliability() {
        check(runMediaReliabilityChecks() == 13)
    }
}
