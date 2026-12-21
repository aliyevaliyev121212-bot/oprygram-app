package app.oprygram

import android.app.Application
import app.oprygram.session.Session

class OpryGramApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Session.init(this)
    }
}
