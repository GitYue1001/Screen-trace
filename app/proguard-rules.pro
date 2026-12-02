# 自用侧载：release 已开启 R8 压缩（isMinifyEnabled = true）与资源裁剪
#
# 本工程不依赖反射与运行时注解；事件类型（EventKind）与结束原因（EndReason）
# 均以 INTEGER 落库，不涉及按枚举名反序列化，因此无需额外 keep 规则。
#
# 若后续引入 Gson/Moshi、Room 反射实体、或按类名动态加载（Class.forName），
# 需要在此处补充对应 keep 规则，否则 release 包会在运行时报 ClassNotFound。
