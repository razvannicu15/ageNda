package ro.noraz.nagenda

import android.app.Application
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.google.android.material.color.DynamicColors

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Android 13+ remembers the per-app language itself (and it can be changed in system settings)
        if (Build.VERSION.SDK_INT < 33) applyLang(Prefs.lang(this))
        DynamicColors.applyToActivitiesIfAvailable(this)
    }

    companion object {
        fun applyLang(l: String) = AppCompatDelegate.setApplicationLocales(
            if (l == "auto") LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(l),
        )
    }
}
