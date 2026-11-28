import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { FEDERATION_MANIFEST } from '../../core/config/config-tokens';
import { availableModules } from '../../core/federation/shell-modules';

@Component({
  selector: 'erp-home',
  imports: [RouterLink],
  templateUrl: './home.html',
  styleUrl: './home.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Home {
  protected readonly modules = availableModules(inject(FEDERATION_MANIFEST));
}
