// Direct chat for the floating console: the same shape RainShell (base.apk,
// dev.rain.shell) uses — an OpenAI-compatible `/chat/completions` endpoint plus
// a few tools executed on the device (PRoot Alpine shell, workspace files).
//
// It exists so the console is never a dead end: when the DSH host has no
// sessions, the console still has a target that talks, runs commands and keeps
// its transcript in the window.

import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

const _rainChannel = MethodChannel('dsh/rain');

class RainMessage {
  RainMessage(this.role, this.text, {this.note, this.toolCalls, this.toolCallId});
  String role;
  String text;
  String? note;
  String? reasoning;
  List<Map<String, dynamic>>? toolCalls;
  String? toolCallId;
}

class RainChatState {
  RainChatState({List<RainMessage>? messages, this.running = false, this.error, this.ready = false})
      : messages = messages ?? [];
  final List<RainMessage> messages;
  final bool running;
  final String? error;

  /// True once an endpoint + key + model are configured.
  final bool ready;
}

class _RoundResult {
  _RoundResult(this.content, this.toolCalls);
  final String content;
  final List<Map<String, dynamic>>? toolCalls;
}

final rainChatProvider = NotifierProvider<RainChatController, RainChatState>(RainChatController.new);

class RainChatController extends Notifier<RainChatState> {
  HttpClient? _client;
  StreamSubscription<String>? _sub;
  bool _cancelled = false;
  int _lastThinkTick = 0;
  Map<String, String> _cfg = const {};

  @override
  RainChatState build() {
    ref.onDispose(() {
      _cancelled = true;
      _client?.close(force: true);
    });
    unawaited(refreshConfig());
    return RainChatState(messages: []);
  }

  Future<Map<String, dynamic>> refreshConfig() async {
    try {
      final raw = await _rainChannel.invokeMethod<Map>('config');
      final map = raw?.cast<String, dynamic>() ?? <String, dynamic>{};
      _cfg = {
        'endpoint': (map['endpoint'] as String? ?? '').trim(),
        'key': (map['key'] as String? ?? '').trim(),
        'model': (map['model'] as String? ?? '').trim(),
      };
      final ready = _cfg['endpoint']!.isNotEmpty &&
          _cfg['key']!.isNotEmpty &&
          _cfg['model']!.isNotEmpty;
      state = RainChatState(messages: state.messages, running: state.running, error: state.error, ready: ready);
      return map;
    } catch (_) {
      return <String, dynamic>{};
    }
  }

  Future<Map<String, dynamic>> installLinux() async {
    try {
      final raw = await _rainChannel.invokeMethod<Map>('install');
      return raw?.cast<String, dynamic>() ?? <String, dynamic>{'ok': false};
    } catch (e) {
      return {'ok': false, 'error': '$e'};
    }
  }

  void _emit() {
    state = RainChatState(
      messages: state.messages,
      running: state.running,
      error: state.error,
      ready: state.ready,
    );
  }

  void clear() {
    state = RainChatState(messages: [], running: false, ready: state.ready);
  }

  void abort() {
    _cancelled = true;
    _sub?.cancel();
    _client?.close(force: true);
    _client = null;
    for (final m in state.messages) {
      if (m.note == '生成中') m.note = '已中断';
    }
    state = RainChatState(messages: state.messages, running: false, ready: state.ready);
  }

  static const _system = '你是 RainShell Android AI 助手，正在手机的悬浮窗里和用户对话。'
      '使用中文，回答简短。可以调用工具管理这台设备：'
      'shell 在 Alpine Linux 沙箱里执行命令（有 /workspace 目录），'
      'list_files / read_file / write_file 读写 /workspace 里的文件。'
      '只根据工具的实际结果回答，不要假称执行成功。';

  static final _tools = [
    {
      'type': 'function',
      'function': {
        'name': 'shell',
        'description': '在 Alpine Linux (PRoot) 沙箱里执行 shell 命令，工作目录 /workspace',
        'parameters': {
          'type': 'object',
          'properties': {'command': {'type': 'string', 'description': '要执行的命令'}},
          'required': ['command'],
        },
      },
    },
    {
      'type': 'function',
      'function': {
        'name': 'list_files',
        'description': '列出 /workspace 下的目录',
        'parameters': {
          'type': 'object',
          'properties': {'path': {'type': 'string'}},
        },
      },
    },
    {
      'type': 'function',
      'function': {
        'name': 'read_file',
        'description': '读取 /workspace 里的文本文件',
        'parameters': {
          'type': 'object',
          'properties': {'path': {'type': 'string'}},
          'required': ['path'],
        },
      },
    },
    {
      'type': 'function',
      'function': {
        'name': 'write_file',
        'description': '写入文本到 /workspace 里的文件，单次上限 64Ki 字符',
        'parameters': {
          'type': 'object',
          'properties': {
            'path': {'type': 'string'},
            'text': {'type': 'string'},
          },
          'required': ['path', 'text'],
        },
      },
    },
  ];

  Future<String> _runTool(String name, Map<String, dynamic> args) async {
    try {
      switch (name) {
        case 'shell':
          final raw = await _rainChannel.invokeMethod<Map>('exec', {
            'cmd': args['command'] ?? '',
            'timeout': 120000,
          });
          final m = raw?.cast<String, dynamic>() ?? {};
          return 'exit=${m['exit']}\n${m['output'] ?? ''}';
        case 'list_files':
          final raw = await _rainChannel.invokeMethod<Map>('list', {'path': args['path'] ?? ''});
          final m = raw?.cast<String, dynamic>() ?? {};
          return (m['error'] ?? m['output'] ?? '').toString();
        case 'read_file':
          final raw = await _rainChannel.invokeMethod<Map>('read', {'path': args['path'] ?? ''});
          final m = raw?.cast<String, dynamic>() ?? {};
          return (m['error'] ?? m['output'] ?? '').toString();
        case 'write_file':
          final raw = await _rainChannel.invokeMethod<Map>('write', {
            'path': args['path'] ?? '',
            'text': args['text'] ?? '',
          });
          final m = raw?.cast<String, dynamic>() ?? {};
          return (m['error'] ?? m['output'] ?? '').toString();
      }
      return '未知工具 $name';
    } catch (e) {
      return '工具执行失败: $e';
    }
  }

  /// Sends [text] and streams the answer into the console's transcript.
  Future<bool> send(String text) async {
    final t = text.trim();
    if (t.isEmpty) return false;
    if (state.running) return false;
    await refreshConfig();
    if (!state.ready) {
      state = RainChatState(
        messages: state.messages,
        running: false,
        error: '未配置接口（长按悬浮球设置 endpoint / key / 模型）',
        ready: false,
      );
      return false;
    }

    _cancelled = false;
    state.messages.add(RainMessage('user', t));
    state = RainChatState(messages: state.messages, running: true, ready: true);

    try {
      for (var round = 0; round < 8; round++) {
        if (_cancelled) break;
        final result = await _round();
        if (_cancelled) break;
        final calls = result.toolCalls;
        if (calls == null || calls.isEmpty) break;
        final assistant = RainMessage('assistant', result.content, toolCalls: calls);
        state.messages.add(assistant);
        _emit();
        for (final c in calls) {
          if (_cancelled) break;
          final fn = (c['function'] as Map?)?.cast<String, dynamic>() ?? const {};
          final name = fn['name'] as String? ?? '';
          Map<String, dynamic> args = const {};
          try {
            final raw = fn['arguments'];
            if (raw is String && raw.trim().isNotEmpty) {
              args = (jsonDecode(raw) as Map).cast<String, dynamic>();
            }
          } catch (_) {}
          final toolMsg = RainMessage('tool', '…', note: name);
          state.messages.add(toolMsg);
          _emit();
          final out = await _runTool(name, args);
          toolMsg.text = out;
          toolMsg.note = null;
          toolMsg.toolCallId = c['id'] as String?;
          _emit();
        }
      }
      state = RainChatState(messages: state.messages, running: false, ready: true);
      return true;
    } catch (e) {
      state = RainChatState(messages: state.messages, running: false, error: '$e', ready: true);
      return false;
    }
  }

  Future<_RoundResult> _round() async {
    final url = Uri.parse('${_cfg['endpoint']}/chat/completions');
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 20);
    _client = client;
    final req = await client.postUrl(url);
    req.headers.set('Content-Type', 'application/json');
    req.headers.set('Authorization', 'Bearer ${_cfg['key']}');
    req.headers.set('Accept', 'text/event-stream');

    final payload = {
      'model': _cfg['model'],
      'stream': true,
      'messages': _wire(),
      'tools': _tools,
      'tool_choice': 'auto',
    };
    req.add(utf8.encode(jsonEncode(payload)));
    final resp = await req.close();
    if (resp.statusCode != 200) {
      final body = await resp.transform(utf8.decoder).join();
      throw HttpException('HTTP ${resp.statusCode}: ${body.length > 200 ? body.substring(0, 200) : body}');
    }

    final bubble = RainMessage('assistant', '', note: '生成中');
    state.messages.add(bubble);
    _emit();

    final toolCalls = <int, Map<String, dynamic>>{};
    var pending = '';
    _lastThinkTick = 0;
    await for (final chunk in resp.transform(utf8.decoder)) {
      pending += chunk;
      while (true) {
        final idx = pending.indexOf('\n');
        if (idx < 0) break;
        final line = pending.substring(0, idx).trim();
        pending = pending.substring(idx + 1);
        if (!line.startsWith('data:')) continue;
        final data = line.substring(5).trim();
        if (data.isEmpty || data == '[DONE]') continue;
        Map<String, dynamic> json;
        try {
          json = (jsonDecode(data) as Map).cast<String, dynamic>();
        } catch (_) {
          continue;
        }
        final choice = ((json['choices'] as List?)?.isNotEmpty ?? false)
            ? (json['choices'] as List).first as Map?
            : null;
        final delta = (choice?['delta'] as Map?)?.cast<String, dynamic>();
        if (delta == null) continue;
        final content = delta['content'];
        if (content is String && content.isNotEmpty) {
          if (bubble.note != null) bubble.note = null;
          bubble.text += content;
          _emit();
        }
        final think = delta['reasoning_content'];
        if (think is String && think.isNotEmpty) {
          bubble.reasoning = (bubble.reasoning ?? '') + think;
          if (bubble.text.isEmpty && (bubble.reasoning!.length ~/ 40) != _lastThinkTick) {
            _lastThinkTick = bubble.reasoning!.length ~/ 40;
            bubble.note = '思考中 ${bubble.reasoning!.length} 字';
            _emit();
          }
        }
        final calls = delta['tool_calls'];
        if (calls is List) {
          for (final raw in calls) {
            final c = (raw as Map).cast<String, dynamic>();
            final i = (c['index'] as num?)?.toInt() ?? 0;
            final slot = toolCalls.putIfAbsent(i, () => {
                  'id': '',
                  'type': 'function',
                  'function': {'name': '', 'arguments': ''},
                });
            if (c['id'] is String && (c['id'] as String).isNotEmpty) slot['id'] = c['id'];
            final fn = (c['function'] as Map?)?.cast<String, dynamic>();
            if (fn != null) {
              final target = (slot['function'] as Map).cast<String, dynamic>();
              if (fn['name'] is String) target['name'] = (target['name'] as String) + (fn['name'] as String);
              if (fn['arguments'] is String) {
                target['arguments'] = (target['arguments'] as String) + (fn['arguments'] as String);
              }
            }
          }
        }
      }
      if (_cancelled) break;
    }

    bubble.note = null;
    _emit();
    client.close();
    _client = null;
    final ordered = toolCalls.keys.toList()..sort();
    return _RoundResult(
      bubble.text,
      ordered.isEmpty ? null : [for (final k in ordered) toolCalls[k]!],
    );
  }

  List<Map<String, dynamic>> _wire() {
    final out = <Map<String, dynamic>>[
      {'role': 'system', 'content': _system},
    ];
    final tail = state.messages.length > 24 ? state.messages.sublist(state.messages.length - 24) : state.messages;
    for (final m in tail) {
      if (m.role == 'tool') {
        out.add({'role': 'tool', 'tool_call_id': m.toolCallId ?? '', 'content': m.text});
      } else if (m.role == 'assistant' && m.toolCalls != null) {
        out.add({'role': 'assistant', 'content': m.text, 'tool_calls': m.toolCalls});
      } else if (m.role == 'assistant') {
        out.add({'role': 'assistant', 'content': m.text});
      } else if (m.role == 'user') {
        out.add({'role': 'user', 'content': m.text});
      }
    }
    return out;
  }
}
