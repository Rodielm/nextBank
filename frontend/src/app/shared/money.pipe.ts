import { Pipe, PipeTransform } from '@angular/core';
import { Money } from '../core/api/models';

/** "1500.00 EUR". The amount stays the server's decimal string: no number conversion, so no rounding can happen. */
@Pipe({ name: 'money' })
export class MoneyPipe implements PipeTransform {
  transform(value: Money | null | undefined): string {
    return value ? `${value.amount} ${value.currency}` : '';
  }
}
