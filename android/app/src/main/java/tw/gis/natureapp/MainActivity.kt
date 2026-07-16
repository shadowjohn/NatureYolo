package tw.gis.natureapp

import android.os.Bundle
import com.getcapacitor.BridgeActivity
import tw.gis.natureapp.detector.NatureDetectorPlugin

class MainActivity : BridgeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        registerPlugin(NatureDetectorPlugin::class.java)
        super.onCreate(savedInstanceState)
    }
}
