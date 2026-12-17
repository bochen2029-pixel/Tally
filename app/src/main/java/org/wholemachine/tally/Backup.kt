package org.wholemachine.tally

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

// Lane: Keep a copy. Export everything to one file, restore it on this or another phone.
// Called first thing in TallyApp.onCreate, before the tape is opened.
fun applyPendingRestore(app:TallyApp){}

@Composable fun BackupPage(vm:HomeModel){
    Column(Modifier.fillMaxSize()){ Header("Keep a copy",vm::closePage) }
}
