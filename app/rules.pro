# Rely on library consumer rules. No reflective persistence or model adapters.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class org.wholemachine.tally.*Worker { *; }
