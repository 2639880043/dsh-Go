// Feeds the floating chat console (`dsh/chat_console`) from the app's own state.
//
// Dart is the brain: it decides what the target list is, which conversation is
// bound and what the transcript says. The native window only draws and reports
// the three things a person can do there — send, abort, pick a target.

import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../state/agent_activity_state.dart' show AgentActivity;
import '../state/attachments.dart';
import '../state/chat_state.dart';
import '../state/hosts_state.dart';
import '../state/notify_state.dart' show agentActivityProvider;
import '../state/sessions_state.dart';
import 'chat_console_channel.dart';
import 'rain_chat.dart';

/// What the console itself remembers: the bound target key and the last problem.
class ChatConsoleState {
  const ChatConsoleState({this.bound, this.problem});

  /// `session:<id>` for a chat, `pid:<n>` for a local engine process.
  final String? bound;
  final String? problem;

  ChatConsoleState copyWith({String? bound, String? problem, bool clearProblem = false}) =>
      ChatConsoleState(
        bound: bound ?? this.bound,
        problem: clearProblem ? null : (problem ?? this.problem),
      );
}

class ChatConsoleController extends Notifier<ChatConsoleState> {
  @override
  ChatConsoleState build() => const ChatConsoleState();

  void bind(String? key) => state = state.copyWith(bound: key, clearProblem: true);

  void problem(String? text) => state = text == null
      ? state.copyWith(clearProblem: true)
      : state.copyWith(problem: text);
}

final chatConsoleProvider = NotifierProvider<ChatConsoleController, ChatConsoleState>(
  ChatConsoleController.new,
);

/// The bound conversation: an explicit session target, else the session the
/// running agent belongs to, else the newest session of the active host.
String? _sessionIdFor(String? bound, AgentActivity? activity, List<SessionSummary> sessions) {
  if (bound != null && bound.startsWith('session:')) {
    final id = bound.substring('session:'.length);
    if (id.isNotEmpty) return id;
  }
  final id = activity?.id;
  if (id != null && id.startsWith('ext:')) {
    final rest = id.substring(4);
    final split = rest.indexOf(':');
    if (split >= 0 && split + 1 < rest.length) return rest.substring(split + 1);
  }
  if (sessions.isNotEmpty) return sessions.first.sessionId;
  return null;
}

const _maxLines = 60;

void _appendLines(ChatState chat, List<Map<String, Object?>> out) {
  for (final item in chat.items) {
    if (item is UserChatItem) {
      final files = item.images.length + item.files.length;
      final text = item.text.trim();
      out.add({
        'role': 'user',
        'text': text.isEmpty && files > 0 ? '[附件 ×$files]' : (text.isEmpty ? '(空消息)' : text),
      });
    } else if (item is AssistantChatItem) {
      final text = item.text.trim();
      if (text.isEmpty && !item.streaming) continue;
      out.add({
        'role': 'assistant',
        'text': text,
        if (item.streaming) 'note': '生成中',
        if (!item.streaming && item.interrupted) 'note': '已中断',
      });
    } else if (item is ToolChatItem) {
      out.add({
        'role': 'assistant',
        'text': '⚙ ${item.name}',
        'note': item.status.name,
      });
    }
  }
  if (out.length > _maxLines) out.removeRange(0, out.length - _maxLines);
}

/// Everything the window shows, recomputed on any change of its inputs.
final chatConsoleSnapshotProvider = Provider<Map<String, Object?>>((ref) {
  final activity = ref.watch(agentActivityProvider);
  final console = ref.watch(chatConsoleProvider);
  final sessions = ref.watch(sessionsProvider).value ?? const <SessionSummary>[];
  final host = ref.watch(activeHostProvider);
  final rain = ref.watch(rainChatProvider);
  final direct = console.bound == 'direct' || (console.bound == null && sessions.isEmpty);
  final sessionId = direct ? null : _sessionIdFor(console.bound, activity, sessions);
  final chat = sessionId == null ? null : ref.watch(chatProvider(sessionId));

  final targets = <Map<String, Object?>>[
    {
      'key': 'direct',
      'title': '本机直连 AI',
      'subtitle': rain.ready ? 'PRoot Alpine · 工具已就绪' : '长按悬浮球设置接口',
      'running': rain.running,
      'host': host.encode(),
    },
    for (final s in sessions.take(30))
      {
        'key': 'session:${s.sessionId}',
        'title': (s.title?.trim().isNotEmpty ?? false) ? s.title!.trim() : '未命名会话',
        'subtitle': s.running ? '运行中 · ${s.sessionId}' : s.sessionId,
        'running': s.running,
        'host': host.encode(),
        'sessionId': s.sessionId,
      },
  ];

  final lines = <Map<String, Object?>>[];
  var streaming = false;
  if (direct) {
    for (final m in rain.messages) {
      if (m.role == 'tool') {
        lines.add({'role': 'assistant', 'text': '⚙ ${m.note ?? '工具'}', 'note': '运行中'});
        continue;
      }
      final text = m.text.trim();
      if (text.isEmpty && m.note == null) continue;
      lines.add({
        'role': m.role == 'user' ? 'user' : 'assistant',
        'text': text.isEmpty ? (m.note ?? '') : text,
        if (m.note != null) 'note': m.note,
      });
    }
    if (lines.length > _maxLines) lines.removeRange(0, lines.length - _maxLines);
    streaming = rain.running;
  } else if (chat != null) {
    for (final item in chat.items) {
      if (item is AssistantChatItem && item.streaming) streaming = true;
    }
    _appendLines(chat, lines);
  }

  final running = activity?.running == true || chat?.running == true || streaming || rain.running;
  final problem = console.problem ?? chat?.error ?? (direct ? rain.error : null);

  return {
    'aiRunning': running,
    'streaming': streaming,
    'bound': console.bound ?? (direct ? 'direct' : (sessionId == null ? null : 'session:$sessionId')),
    'targets': targets,
    'lines': lines,
    if (problem != null) 'problem': problem.length > 100 ? problem.substring(0, 100) : problem,
  };
});

/// The current conversation for actions coming from the window.
String? _currentSessionId(Ref ref) {
  final console = ref.read(chatConsoleProvider);
  final activity = ref.read(agentActivityProvider);
  final sessions = ref.read(sessionsProvider).value ?? const <SessionSummary>[];
  return _sessionIdFor(console.bound, activity, sessions);
}

Future<Object?> _send(Ref ref, Object? raw) async {
  final args = raw is Map ? raw : const {};
  final text = (args['text'] as String? ?? '').trim();

  final attachments = <DraftAttachment>[];
  final rawAttachments = args['attachments'];
  if (rawAttachments is List) {
    for (final entry in rawAttachments) {
      if (entry is! Map) continue;
      final bytes = entry['bytes'];
      if (bytes is! Uint8List || bytes.isEmpty || bytes.length > 24 * 1024 * 1024) continue;
      final name = (entry['name'] as String?)?.trim();
      final mime = entry['mime'] as String?;
      attachments.add(
        DraftAttachment(
          name: name == null || name.isEmpty ? 'file' : name,
          bytes: bytes,
          mediaType: mime != null && mime.startsWith('image/') ? mime : null,
        ),
      );
    }
  }
  if (text.isEmpty && attachments.isEmpty) return null;

  final console = ref.read(chatConsoleProvider);
  final sessions = ref.read(sessionsProvider).value ?? const <SessionSummary>[];
  if (console.bound == 'direct' || (console.bound == null && sessions.isEmpty)) {
    ref.read(chatConsoleProvider.notifier).problem(null);
    final ok = await ref.read(rainChatProvider.notifier).send(text.isEmpty ? '[附件]' : text);
    if (!ok && ref.mounted) {
      ref.read(chatConsoleProvider.notifier).problem(ref.read(rainChatProvider).error ?? '发送失败');
    }
    return {'sent': ok, 'sessionId': 'direct'};
  }

  final id = _currentSessionId(ref);
  if (id == null) {
    ref.read(chatConsoleProvider.notifier).problem('没有可用的会话');
    return null;
  }
  ref.read(chatConsoleProvider.notifier).problem(null);
  final chat = ref.read(chatProvider(id).notifier);
  final ok = await chat.send(text, attachments: attachments);
  if (!ok && ref.mounted) {
    ref.read(chatConsoleProvider.notifier).problem(ref.read(chatProvider(id)).error ?? '发送失败');
  }
  return {'sent': ok, 'sessionId': id};
}

Future<Object?> _handle(Ref ref, MethodCall call) async {
  final args = call.arguments is Map ? call.arguments as Map : const {};
  switch (call.method) {
    case 'pickTarget':
      final key = args['key'];
      if (key is String && key.isNotEmpty) {
        ref.read(chatConsoleProvider.notifier).bind(key);
      }
      return null;
    case 'abort':
      final sessions = ref.read(sessionsProvider).value ?? const <SessionSummary>[];
      final bound = ref.read(chatConsoleProvider).bound;
      if (bound == 'direct' || (bound == null && sessions.isEmpty)) {
        ref.read(rainChatProvider.notifier).abort();
        return null;
      }
      final id = _currentSessionId(ref);
      if (id == null) return null;
      try {
        await ref.read(chatProvider(id).notifier).cancel();
      } catch (_) {}
      return null;
    case 'send':
      return _send(ref, call.arguments);
  }
  return null;
}

/// Watch it to keep the window fed. Fails quietly: no native side in tests, or
/// the window permission has not been granted yet.
final chatConsoleBridgeProvider = Provider<void>((ref) {
  final channel = ref.watch(chatConsoleChannelProvider);
  channel.setActionHandler((call) => _handle(ref, call));
  ref.onDispose(() => channel.setActionHandler(null));

  var permissionChecked = false;
  var permissionOk = false;
  var asked = false;

  Future<void> boot() async {
    if (permissionChecked) return;
    permissionChecked = true;
    final status = await channel.status();
    permissionOk = status['permission'] == true;
    if (permissionOk) await channel.setEnabled(true);
  }

  unawaited(boot());

  Timer? timer;
  ref.onDispose(() => timer?.cancel());
  void schedule(Map<String, Object?> snapshot) {
    timer?.cancel();
    timer = Timer(const Duration(milliseconds: 120), () {
      unawaited(channel.push(snapshot));
    });
  }

  ref.listen<Map<String, Object?>>(chatConsoleSnapshotProvider, (_, next) {
    if (!permissionOk) {
      unawaited(boot());
      if (!permissionOk && !asked && next['aiRunning'] == true) {
        asked = true;
        unawaited(channel.requestPermission());
      }
    }
    schedule(next);
  }, fireImmediately: true);
});
