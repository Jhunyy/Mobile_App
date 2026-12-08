package com.apcida.smishingdetector.view.dialog

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.apcida.smishingdetector.R

object DarkAlertDialog {
    fun builder(context: Context): AlertDialog.Builder =
        AlertDialog.Builder(context, R.style.Theme_ApCiDa_DarkAlert)
}
