# P3：灯调试页（协议暂不扩展）

日期：2026-12-13  
选择：C — 保持 4 字节包；新增手动发灯调试页。

## 范围

- Settings →「灯调试」→ LampDebugActivity
- 按钮：左转、右转、直行、到达
- 显示最近一次 hex；依赖已连接的 LampBleClient（调试页内新建客户端并 start）
