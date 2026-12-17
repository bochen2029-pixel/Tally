package org.wholemachine.tally

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import okhttp3.Interceptor

// Lane: usage on this phone. Placed first in the app's OkHttp chain.
fun usageMeter(app:TallyApp):Interceptor=Interceptor{chain->chain.proceed(chain.request())}

@Composable fun UsagePage(vm:HomeModel){
    Column(Modifier.fillMaxSize()){ Header("Usage",vm::closePage) }
}
