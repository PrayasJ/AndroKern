package dev.androkern.app.setup

import dev.androkern.app.home.outcomeCopy
import dev.androkern.app.Startup
import dev.androkern.app.ui.reducedMotion
import dev.androkern.app.ui.showsCursor
import dev.androkern.installer.InstallException
import dev.androkern.installer.InstallStage
import dev.androkern.installer.InsufficientSpaceException
import dev.androkern.installer.guest.LoginShell
import dev.androkern.installer.net.DiskFullException
import dev.androkern.installer.net.DownloadException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupModelTest {
    @Test fun weightsSumToOneHundredAndCoverEveryStage() {
        assertEquals(100, SetupModel.STAGE_WEIGHT.values.sum())
        assertEquals(InstallStage.values().toSet(), SetupModel.STAGE_WEIGHT.keys)
    }

    @Test fun overallFractionCountsFinishedStagesAndPartOfTheRunningOne() {
        assertEquals(0f, SetupModel.overallFraction(emptyList(), null, null))
        assertEquals(0.01f, SetupModel.overallFraction(listOf(InstallStage.PREFLIGHT), InstallStage.DOWNLOAD, 0f), 1e-6f)
        assertEquals(0.13f, SetupModel.overallFraction(listOf(InstallStage.PREFLIGHT), InstallStage.DOWNLOAD, 0.5f), 1e-6f)
        assertEquals(1f, SetupModel.overallFraction(InstallStage.values().toList(), null, null))
        // a finished stage never counts twice, and a bad fraction is clamped
        assertEquals(0.25f, SetupModel.overallFraction(listOf(InstallStage.PREFLIGHT, InstallStage.DOWNLOAD), InstallStage.DOWNLOAD, 2f), 1e-6f)
    }

    @Test fun etaNeedsEnoughToGoOn() {
        assertNull(SetupModel.etaMinutes(60_000, 0.01f))
        assertNull(SetupModel.etaMinutes(5_000, 0.5f))
        assertNull(SetupModel.etaMinutes(60_000, 1f))
        assertEquals(1, SetupModel.etaMinutes(60_000, 0.9f))
        assertEquals(2, SetupModel.etaMinutes(180_000, 0.62f)) // 180 s * 0.38 / 0.62 = 110 s -> 2 min
    }

    @Test fun stepLineMatchesTheDesignCopy() {
        assertEquals("Step 5 of 8 · about 2 minutes left", SetupModel.stepLine(5, 8, 2))
        assertEquals("Step 5 of 8 · about 1 minute left", SetupModel.stepLine(5, 8, 1))
        assertEquals("Step 1 of 8", SetupModel.stepLine(0, 8, null))
        assertEquals("Step 8 of 8", SetupModel.stepLine(9, 8, null))
    }

    @Test fun shellStageNamesTheChosenShell() {
        assertEquals("Setting up zsh", SetupModel.stageTitle(InstallStage.SHELL, LoginShell.ZSH))
        assertEquals("Setting up bash", SetupModel.stageTitle(InstallStage.SHELL, LoginShell.BASH))
        assertEquals("Unpacking", SetupModel.stageTitle(InstallStage.EXTRACT, LoginShell.ZSH))
    }

    @Test fun stageDetails() {
        assertEquals("1.8 GB free", SetupModel.stageDetail(InstallStage.PREFLIGHT, LoginShell.ZSH, true, false, 1_800_000_000, 0, 0))
        assertNull(SetupModel.stageDetail(InstallStage.PREFLIGHT, LoginShell.ZSH, false, true, 1_800_000_000, 0, 0))
        assertEquals("12 of 30 MB", SetupModel.stageDetail(InstallStage.DOWNLOAD, LoginShell.ZSH, false, true, 0, 12_000_000, 30_000_000))
        assertEquals("30 MB, verified", SetupModel.stageDetail(InstallStage.DOWNLOAD, LoginShell.ZSH, true, false, 0, 30_000_000, 30_000_000))
        assertEquals("git, curl, zsh, fzf", SetupModel.stageDetail(InstallStage.PACKAGES, LoginShell.ZSH, false, false, 0, 0, 0))
        assertNull(SetupModel.stageDetail(InstallStage.SHELL, LoginShell.BASH, false, false, 0, 0, 0))
        assertEquals("Oh My Zsh, plugins, Powerlevel10k", SetupModel.stageDetail(InstallStage.SHELL, LoginShell.ZSH, false, false, 0, 0, 0))
    }

    @Test fun sizes() {
        assertEquals("1.5 GB", SetupModel.gb(1_500_000_000))
        assertEquals("640 MB", SetupModel.gb(640_000_000))
    }

    @Test fun noSpaceIsRecognisedFromThePreflightAndFromAFullDisk() {
        val pre = SetupModel.classify(InsufficientSpaceException(640, 210), 0, 0)
        assertEquals(InstallFailure.NoSpace(640, 210), pre)
        val full = SetupModel.classify(InstallException(InstallStage.DOWNLOAD, "x", DiskFullException()), 5, 10, freeMb = 3)
        assertEquals(InstallFailure.NoSpace(null, 3), full)
    }

    @Test fun offlineNeedsAnUnreachableNetworkDuringTheDownload() {
        val net = DownloadException("download failed after 5 attempts", false, UnknownHostException("deb.example"))
        assertEquals(InstallFailure.Offline(41), SetupModel.classify(InstallException(InstallStage.DOWNLOAD, "x", net), 41, 100))
        assertEquals(InstallFailure.Offline(null), SetupModel.classify(InstallException(InstallStage.DOWNLOAD, "x", net), 0, 0))
        // the same error in another stage is not "offline"
        assertIs<InstallFailure.Other>(SetupModel.classify(InstallException(InstallStage.PACKAGES, "x", UnknownHostException("deb")), 0, 0))
        // a server refusal is not "offline" either
        assertIs<InstallFailure.Other>(SetupModel.classify(InstallException(InstallStage.DOWNLOAD, "x", DownloadException("HTTP 404", false)), 0, 0))
    }

    @Test fun cancelAndOtherErrors() {
        assertEquals(InstallFailure.Cancelled, SetupModel.classify(InstallException(InstallStage.EXTRACT, "cancelled"), 0, 0))
        assertEquals(InstallFailure.Other("boom"), SetupModel.classify(IllegalStateException("boom"), 0, 0))
    }

    @Test fun welcomeLabels() {
        assertEquals("Needed", SetupModel.notificationsLabel(false)); assertEquals("Allowed", SetupModel.notificationsLabel(true))
        assertEquals("Recommended", SetupModel.batteryLabel(false)); assertEquals("Allowed", SetupModel.batteryLabel(true))
        assertTrue(SetupModel.storageEnough(18_000, 450)); assertFalse(SetupModel.storageEnough(210, 450))
        assertEquals("Enough", SetupModel.storageLabel(true)); assertEquals("Low", SetupModel.storageLabel(false))
    }

    @Test fun p10kIsOfferedOnceForZshOnly() {
        assertTrue(SetupModel.shouldOfferP10k("zsh", alreadyOffered = false, hasP10kConfig = false))
        assertFalse(SetupModel.shouldOfferP10k("zsh", true, false))
        assertFalse(SetupModel.shouldOfferP10k("zsh", false, true))
        assertFalse(SetupModel.shouldOfferP10k("bash", false, false))
        assertFalse(SetupModel.shouldOfferP10k(null, false, false))
        assertEquals("zsh -ic 'p10k configure'\n", SetupModel.p10kCommand(dev.androkern.installer.guest.GuestScripts.P10K_WIZARD))
    }

    @Test fun outcomeCopyFollowsTheStateBoards() {
        val safe = outcomeCopy(Startup.Outcome.SafeMode(dev.androkern.installer.Report(emptyList()), 3))
        assertEquals("Started in safe mode", safe?.title)
        assertEquals("AndroKern did not start 3 times in a row. Your files and system are untouched.", safe?.body)
        val old = outcomeCopy(Startup.Outcome.TooOld(9, 7))
        assertEquals("Your data is from a newer version", old?.title)
        assertTrue(old!!.body.startsWith("This app is older than the data on this device, so it will not touch it."))
        assertEquals("boom", outcomeCopy(Startup.Outcome.Failed("boom", null))?.body)
    }

    @Test fun splashAndMotion() {
        assertTrue(showsCursor("starting Debian")); assertTrue(showsCursor("checking layout…")); assertFalse(showsCursor("running doctor ✓"))
        assertTrue(reducedMotion(0f)); assertFalse(reducedMotion(1f))
    }
}
