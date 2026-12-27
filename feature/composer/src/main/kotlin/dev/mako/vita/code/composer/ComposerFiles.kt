package dev.mako.vita.code.composer

import androidx.core.content.FileProvider

/** Lets another app show one attached file. A class of its own, so it cannot clash with other providers. */
class ComposerFiles : FileProvider()
