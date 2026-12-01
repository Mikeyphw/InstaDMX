package com.goldrift.instadm

import org.junit.Test

class MediaReliabilityTest {
    @Test fun repositoryDownloadReliability() {
        check(runDownloadReliabilityChecks() == 5)
    }

    @Test fun cacheAndExportReliability() {
        check(runMediaReliabilityChecks() == 13)
    }
}
