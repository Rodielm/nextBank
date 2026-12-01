import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { describeError } from '../core/api/problem';

@Component({
  selector: 'app-error',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (error()) {
      <div class="banner error" role="alert">
        <strong>{{ view().message }}</strong>
        @if (view().correlationId) {
          <small> Reference: {{ view().correlationId }}</small>
        }
      </div>
    }
  `,
})
export class ErrorBanner {
  readonly error = input<unknown>(null);
  protected view() {
    return describeError(this.error());
  }
}
