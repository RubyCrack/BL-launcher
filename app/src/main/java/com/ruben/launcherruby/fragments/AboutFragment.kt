package com.ruben.launcherruby.fragments

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.ruben.launcherruby.R

class AboutFragment : Fragment() {

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val root = inflater.inflate(R.layout.fragment_about, container, false)

        root.findViewById<TextView>(R.id.infoModel).text = "Modelo: ${Build.MODEL}"
        root.findViewById<TextView>(R.id.infoAndroid).text = "Android: ${Build.VERSION.RELEASE}"
        root.findViewById<TextView>(R.id.infoFirmware).text = "Firmware: ${Build.DISPLAY}"

        return root
    }
}