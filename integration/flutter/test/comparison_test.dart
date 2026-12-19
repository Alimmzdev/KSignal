import 'dart:async';
import 'dart:io';
import 'package:flutter_test/flutter_test.dart';
import 'package:signalr_netcore/default_reconnect_policy.dart';
import 'package:signalr_netcore/iretry_policy.dart';
import 'package:signalr_netcore/signalr_client.dart';

// In signalr_netcore 1.4.4 an early poll response clears the handshake
// completer before start() awaits it. Deliver the first nonempty GET after
// the handshake POST returns. Keep all HTTP calls and responses intact.
class OrderedHandshakeClient extends WebSupportingHttpClient {
  OrderedHandshakeClient() : super(null);

  final _posted = Completer<void>();

  @override
  Future<SignalRHttpResponse> send(SignalRHttpRequest request) async {
    final response = await super.send(request);
    final method = request.method?.toUpperCase();
    if (method == 'POST' && !_posted.isCompleted &&
        Uri.parse(request.url!).queryParameters.containsKey('id')) {
      Timer.run(() => _posted.complete());
    }
    if (method == 'GET' && response.content is String &&
        (response.content as String).isNotEmpty && !_posted.isCompleted) {
      await _posted.future.timeout(const Duration(seconds: 10));
    }
    return response;
  }
}

void main() {
  test('compare Flutter with the Kotlin JVM run on the same hub', () async {
    final url = Platform.environment['KSIGNAL_INTEROP_URL']!;
    final expected = File(Platform.environment['KSIGNAL_TRACE']!).readAsLinesSync();
    final policy = DefaultRetryPolicy();
    final trace = [
      for (var i = 0; i <= 4; i++)
        'retry ${policy.nextRetryDelayInMilliseconds(RetryContext(0, i, Exception()))}',
    ];

    for (final transport in [
      HttpTransportType.WebSockets,
      HttpTransportType.LongPolling,
    ]) {
      var reads = 0;
      final hub = HubConnectionBuilder().withUrl(url, options: HttpConnectionOptions(
        transport: transport,
        httpClient: transport == HttpTransportType.LongPolling
            ? OrderedHandshakeClient()
            : null,
        requestTimeout: 10000,
        accessTokenFactory: () async => 'test-${++reads}',
      )).build();
      hub.baseUrl = Uri.parse(url).resolve('/backup').toString();
      hub.keepAliveIntervalInMilliseconds = 5000;
      hub.serverTimeoutInMilliseconds = 20000;
      try {
        await hub.start();
        trace.add('${transport.name} ${hub.state!.name}');
        trace.add('${await hub.invoke("Endpoint")}');
        final before = reads;
        trace.add('${await hub.invoke("Echo", args: <Object>["sample"])}');
        trace.add('refreshed ${reads > before}');
      } finally {
        await hub.stop();
      }
      trace.add(hub.state!.name);
    }
    expect(trace, expected);
  });
}
