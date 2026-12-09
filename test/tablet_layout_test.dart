import 'package:bio_clock/main.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  for (final size in [
    const Size(1280, 800),
    const Size(1024, 600),
    const Size(800, 1280),
    const Size(390, 844),
  ]) {
    testWidgets('scan is accessible at ${size.width} x ${size.height}', (
      tester,
    ) async {
      tester.view.physicalSize = size;
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      await tester.pumpWidget(const BioClock());
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      expect(
        find.byKey(const ValueKey('kiosk-scan-button')).hitTestable(),
        findsOneWidget,
      );
      expect(
        find.byType(NavigationRail),
        size.width >= 600 ? findsOneWidget : findsNothing,
      );
      expect(
        find.byType(NavigationBar),
        size.width < 600 ? findsOneWidget : findsNothing,
      );
      expect(find.textContaining('Fingerprint'), findsNothing);
    });
  }
  testWidgets('rotation preserves the enrolment form', (tester) async {
    tester.view.physicalSize = const Size(800, 1280);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(const BioClock());
    await tester.tap(find.text('Enrol'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).at(0), 'BC-123');
    tester.view.physicalSize = const Size(1280, 800);
    await tester.pumpAndSettle();
    expect(find.text('BC-123'), findsOneWidget);
    expect(find.text('Enrol a new worker'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
