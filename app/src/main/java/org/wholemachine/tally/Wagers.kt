package org.wholemachine.tally

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

// Lane: the tally. Wagers with a date, settled by the writer, and the score.
@Composable fun TallyPage(vm:HomeModel){
    Column(Modifier.fillMaxSize()){ Header("The tally",vm::closePage) }
}
