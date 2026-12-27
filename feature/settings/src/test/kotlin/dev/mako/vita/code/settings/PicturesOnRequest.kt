package dev.mako.vita.code.settings

import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner

/**
 * For classes that only draw pictures for somebody to look at. Without a folder for them their tests are reported as ignored
 * before Robolectric starts an Android, of which some of them want another one each.
 */
class PicturesOnRequest(type: Class<*>) : RobolectricTestRunner(type) {
    override fun isIgnored(child: FrameworkMethod): Boolean = System.getenv("VITA_PICTURES") == null || super.isIgnored(child)
}
