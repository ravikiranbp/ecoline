import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormsModule } from '@angular/forms';
import { LowercaseInput } from './lowercase-input';

@Component({
  imports: [FormsModule, LowercaseInput],
  template: `
    <input id="email" type="email" name="email" [(ngModel)]="email">
    <input id="identifier" name="identifier" appLowercase [(ngModel)]="identifier">
    <input id="name" name="name" [(ngModel)]="name">
  `,
})
class Host {
  email = '';
  identifier = '';
  name = '';
}

describe('LowercaseInput', () => {
  it('lower-cases email fields and marked fields as the user types, and leaves other fields alone', async () => {
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    await fixture.whenStable();
    const type = (id: string, value: string) => {
      const input = fixture.nativeElement.querySelector('#' + id) as HTMLInputElement;
      input.value = value;
      input.dispatchEvent(new Event('input'));
      return input;
    };

    expect(type('email', 'Admin@EuroLine.COM').value).toBe('admin@euroline.com');
    expect(type('identifier', 'Ravi@Example.com').value).toBe('ravi@example.com');
    type('name', 'Ravi Kiran');
    expect(fixture.componentInstance.email).toBe('admin@euroline.com');
    expect(fixture.componentInstance.identifier).toBe('ravi@example.com');
    expect(fixture.componentInstance.name).toBe('Ravi Kiran');
  });
});
