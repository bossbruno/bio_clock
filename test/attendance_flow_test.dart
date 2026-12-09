import 'dart:typed_data';

import 'package:bio_clock/main.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  const channel = MethodChannel('bioclock/attendance');
  TestWidgetsFlutterBinding.ensureInitialized();
  late List<MethodCall> calls;
  late List<Map<String, Object?>> visits;
  late bool cancelCapture;
  late bool rejectMatch;

  setUp(() {
    calls = [];
    visits = [];
    cancelCapture = false;
    rejectMatch = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          calls.add(call);
          switch (call.method) {
            case 'capture':
              return cancelCapture ? null : Float32List(128);
            case 'recognise':
              if (rejectMatch) {
                throw PlatformException(
                  code: 'attendance',
                  message: 'Face match uncertain. Try again.',
                );
              }
              return {
                'id': 'PILOT-01',
                'name': 'Pilot Tester',
                'visit': visits.isNotEmpty && visits.last['departure'] == null
                    ? 1
                    : null,
              };
            case 'record':
              final args = call.arguments as Map;
              if (args['visit'] == null) {
                visits.add({
                  'id': 'PILOT-01',
                  'name': 'Pilot Tester',
                  'arrival': 1796551200000,
                  'departure': null,
                });
              } else {
                visits.last['departure'] = 1796554800000;
              }
              return null;
            case 'history':
              return visits;
            case 'workers':
              return [
                {
                  'id': 'EXISTING',
                  'name': 'Existing Worker',
                  'department': 'Finance',
                  'location': 'HQ',
                  'clockedIn': false,
                },
              ];
            case 'enrol':
              return null;
            default:
              throw MissingPluginException();
          }
        });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<void> scan(WidgetTester tester) async {
    await tester.ensureVisible(find.text('Scan my face'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Scan my face'));
    // The progress indicator keeps animating while confirmation is open.
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  testWidgets('three captures are sent together for enrolment', (tester) async {
    await tester.pumpWidget(const BioClock());
    await tester.tap(find.text('Enrol'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).at(0), ' PILOT-01 ');
    await tester.enterText(find.byType(TextField).at(1), ' Pilot Tester ');
    await tester.enterText(find.byType(TextField).at(2), ' Operations ');
    await tester.enterText(find.byType(TextField).at(3), ' Branch office ');
    tester.testTextInput.hide();
    FocusManager.instance.primaryFocus?.unfocus();
    await tester.pumpAndSettle();
    for (
      var i = 0;
      i < 10 && find.text('Start enrolment').hitTestable().evaluate().isEmpty;
      i++
    ) {
      await tester.drag(find.byType(ListView).first, const Offset(0, -200));
      await tester.pumpAndSettle();
    }
    await tester.tap(find.text('Start enrolment'));
    await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'capture'), hasLength(3));
    final args = calls.singleWhere((c) => c.method == 'enrol').arguments as Map;
    expect(args['id'], 'PILOT-01');
    expect(args['name'], 'Pilot Tester');
    expect(args['department'], 'Operations');
    expect(args['location'], 'Branch office');
    expect(args['samples'], hasLength(3));
    expect(find.text('Pilot Tester is enrolled.'), findsOneWidget);
  });

  testWidgets('department and location are required before capture', (
    tester,
  ) async {
    await tester.pumpWidget(const BioClock());
    await tester.tap(find.text('Enrol'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).at(0), 'BC-001');
    await tester.enterText(find.byType(TextField).at(1), 'Test Worker');
    tester.testTextInput.hide();
    FocusManager.instance.primaryFocus?.unfocus();
    await tester.pumpAndSettle();
    for (
      var i = 0;
      i < 10 && find.text('Start enrolment').hitTestable().evaluate().isEmpty;
      i++
    ) {
      await tester.drag(find.byType(ListView).first, const Offset(0, -200));
      await tester.pumpAndSettle();
    }
    await tester.tap(find.text('Start enrolment'));
    await tester.pumpAndSettle();
    expect(
      find.text('Enter a department and assigned location.'),
      findsOneWidget,
    );
    expect(calls.where((c) => c.method == 'capture'), isEmpty);
  });

  testWidgets(
    'workers are listed separately and cannot be edited on the kiosk',
    (tester) async {
      await tester.pumpWidget(const BioClock());
      await tester.tap(find.text('Workers'));
      await tester.pumpAndSettle();
      expect(find.text('Existing Worker'), findsOneWidget);
      expect(find.text('Department · Finance'), findsOneWidget);
      expect(find.text('Complete existing worker details'), findsNothing);
      expect(find.text('Start enrolment'), findsNothing);
      await tester.enterText(find.byType(TextField), 'No match');
      await tester.pumpAndSettle();
      expect(find.text('No matching workers'), findsOneWidget);
    },
  );

  testWidgets('duplicate staff ID is rejected before opening the camera', (
    tester,
  ) async {
    await tester.pumpWidget(const BioClock());
    await tester.tap(find.text('Enrol'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).at(0), 'existing');
    await tester.enterText(find.byType(TextField).at(1), 'Existing Worker');
    await tester.enterText(find.byType(TextField).at(2), 'Finance');
    await tester.enterText(find.byType(TextField).at(3), 'HQ');
    tester.testTextInput.hide();
    FocusManager.instance.primaryFocus?.unfocus();
    await tester.pumpAndSettle();
    for (
      var i = 0;
      i < 10 && find.text('Start enrolment').hitTestable().evaluate().isEmpty;
      i++
    ) {
      await tester.drag(find.byType(ListView).first, const Offset(0, -200));
      await tester.pumpAndSettle();
    }
    await tester.tap(find.text('Start enrolment'));
    await tester.pumpAndSettle();
    expect(
      find.textContaining('This staff ID is already enrolled.'),
      findsOneWidget,
    );
    expect(calls.where((c) => c.method == 'capture'), isEmpty);
  });

  testWidgets('confirmed in and out display both times in history', (
    tester,
  ) async {
    await tester.pumpWidget(const BioClock());
    await scan(tester);
    expect(calls.where((c) => c.method == 'record'), isEmpty);
    await tester.tap(find.widgetWithText(FilledButton, 'Clock in'));
    await tester.pumpAndSettle();
    expect(find.text('Pilot Tester clocked in.'), findsOneWidget);
    await scan(tester);
    expect(find.text('Clock out now?'), findsOneWidget);
    await tester.tap(find.widgetWithText(FilledButton, 'Clock out'));
    await tester.pumpAndSettle();
    final records = calls.where((c) => c.method == 'record').toList();
    expect(records, hasLength(2));
    expect((records[0].arguments as Map)['visit'], isNull);
    expect((records[1].arguments as Map)['visit'], 1);
    await tester.tap(find.text('History'));
    await tester.pumpAndSettle();
    expect(find.text('Pilot Tester · PILOT-01'), findsOneWidget);
    expect(find.textContaining('In ·'), findsOneWidget);
    expect(find.textContaining('Out ·'), findsOneWidget);
    expect(find.text('Currently clocked in'), findsNothing);
  });

  testWidgets('cancelling a match never records attendance', (tester) async {
    await tester.pumpWidget(const BioClock());
    await scan(tester);
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();
    expect(find.text('Attendance cancelled.'), findsOneWidget);
    expect(calls.where((c) => c.method == 'record'), isEmpty);
    await tester.tap(find.text('History'));
    await tester.pumpAndSettle();
    expect(find.text('No attendance recorded yet.'), findsOneWidget);
  });

  testWidgets('rejected recognition never offers confirmation or records', (
    tester,
  ) async {
    rejectMatch = true;
    await tester.pumpWidget(const BioClock());
    await scan(tester);
    expect(find.text('Face match uncertain. Try again.'), findsOneWidget);
    expect(find.byType(AlertDialog), findsNothing);
    expect(calls.where((c) => c.method == 'record'), isEmpty);
  });

  testWidgets('cancelled capture never calls recognition or record', (
    tester,
  ) async {
    cancelCapture = true;
    await tester.pumpWidget(const BioClock());
    await scan(tester);
    expect(find.text('Scan cancelled.'), findsOneWidget);
    expect(calls.map((c) => c.method), ['capture']);
  });
}
