package org.wholemachine.tally

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

// Lane: the bound volume. A typeset book of a correspondence, made on the phone.
@Composable fun BookPage(vm:HomeModel){
    Column(Modifier.fillMaxSize()){ Header("Bound volume",vm::closePage) }
}
