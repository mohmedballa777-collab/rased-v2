package com.future.rased

import android.os.Bundle
import com.getcapacitor.BridgeActivity

class MainActivity : BridgeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        registerPlugin(RasedReceiptPlugin::class.java)
        super.onCreate(savedInstanceState)
    }
}
