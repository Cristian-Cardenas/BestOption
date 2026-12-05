import 'package:flutter_test/flutter_test.dart';
import 'package:bo2/main.dart';

void main() {
  testWidgets('shows overlay controls', (tester) async {
    await tester.pumpWidget(const OverlayApp());
    expect(find.text('Registros'), findsOneWidget);
    expect(find.text('Guardar registros'), findsOneWidget);
  });
}
