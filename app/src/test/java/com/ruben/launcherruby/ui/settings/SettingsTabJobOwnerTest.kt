package com.ruben.launcherruby.ui.settings

import java.util.concurrent.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTabJobOwnerTest {

    @Test fun replaceCancelsThePreviousJobOnce() {
        val owner = SettingsTabJobOwner()
        val firstJob = Job()
        val secondJob = Job()
        var firstJobCancellations = 0
        firstJob.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                firstJobCancellations++
            }
        }

        owner.replace(firstJob)
        owner.replace(secondJob)

        assertEquals(1, firstJobCancellations)
    }

    @Test fun clearCancelsTheCurrentJobOnce() {
        val owner = SettingsTabJobOwner()
        val job = Job()
        var cancellations = 0
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                cancellations++
            }
        }

        owner.replace(job)
        owner.clear()

        assertEquals(1, cancellations)
    }

    @Test fun replacingWithTheSameJobDoesNotCancelIt() {
        val owner = SettingsTabJobOwner()
        val job = Job()
        var cancellations = 0
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                cancellations++
            }
        }

        owner.replace(job)
        owner.replace(job)

        assertEquals(0, cancellations)
    }

    @Test fun replaceFromCancelsThePreviousJobBeforeCreatingTheNextOne() {
        val owner = SettingsTabJobOwner()
        val events = mutableListOf<String>()
        val firstJob = Job().also { job ->
            job.invokeOnCompletion { cause ->
                if (cause is CancellationException) events += "cancel-old"
            }
        }
        owner.replace(firstJob)

        owner.replaceFrom {
            events += "create-new"
            Job()
        }

        assertEquals(listOf("cancel-old", "create-new"), events)
    }

    @Test fun repeatedClearIsHarmless() {
        val owner = SettingsTabJobOwner()
        val job = Job()
        var cancellations = 0
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                cancellations++
            }
        }

        owner.replace(job)
        owner.clear()
        owner.clear()

        assertEquals(1, cancellations)
    }
}
