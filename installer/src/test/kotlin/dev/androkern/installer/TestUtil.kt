package dev.androkern.installer

import java.io.File
import java.nio.file.Files

fun tempRoot(): File = Files.createTempDirectory("androkern-test").toFile().also { it.deleteOnExit() }

fun newLayout(): Layout = Layout(tempRoot()).also { it.ensure() }
