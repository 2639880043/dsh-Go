// The Dart end of `dsh/chat_console` (chatconsole/ChatConsoleNative.kt).
//
// Direction split: Dart pushes one snapshot per change (the native side never
// asks for state), native sends back the three things a person can do in the
// window: send, abort, pick a target.

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

typedef ChatConsoleActionHandler = Future<Object?> Function(MethodCall call);

class ChatConsoleChannel {
  ChatConsoleChannel() {
    _channel.setMethodCallHandler((call) async {
      final handler = _handler;
      if (handler == null) return null;
      try {
        return await handler(call);
      } catch (_) {
        return null;
      }
    });
  }

  static const _channel = MethodChannel('dsh/chat_console');

  ChatConsoleActionHandler? _handler;

  void setActionHandler(ChatConsoleActionHandler? handler) => _handler = handler;

  /// One snapshot. Never throws: no native side in tests, or the console is off.
  Future<void> push(Map<String, Object?> snapshot) async {
    try {
      await _channel.invokeMethod('push', snapshot);
    } catch (_) {}
  }

  Future<Map<String, Object?>> setEnabled(bool enabled) async {
    try {
      final raw = await _channel.invokeMethod('setEnabled', {'enabled': enabled});
      return raw is Map ? Map<String, Object?>.from(raw) : const {};
    } catch (_) {
      return const {};
    }
  }

  Future<Map<String, Object?>> status() async {
    try {
      final raw = await _channel.invokeMethod('status');
      return raw is Map ? Map<String, Object?>.from(raw) : const {};
    } catch (_) {
      return const {};
    }
  }

  Future<void> requestPermission() async {
    try {
      await _channel.invokeMethod('requestPermission');
    } catch (_) {}
  }

  Future<void> expand() async {
    try {
      await _channel.invokeMethod('expand');
    } catch (_) {}
  }

  Future<void> collapse() async {
    try {
      await _channel.invokeMethod('collapse');
    } catch (_) {}
  }
}

final chatConsoleChannelProvider = Provider<ChatConsoleChannel>((ref) => ChatConsoleChannel());
