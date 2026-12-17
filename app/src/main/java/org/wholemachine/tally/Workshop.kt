package org.wholemachine.tally

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

// Lane: the workshop. Optional E2B temporary computers.
@Composable fun WorkshopPage(vm:HomeModel){
    Column(Modifier.fillMaxSize()){ Header("Workshop",vm::closePage) }
}
