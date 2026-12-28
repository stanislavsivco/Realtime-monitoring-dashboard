import { Component, OnInit, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive } from '@angular/router';
import { AuthService } from '../services/auth.service';
import { WebsocketService } from '../services/websocket.service';
import { ThemeService } from '../services/theme.service';

@Component({
  selector: 'app-navbar',
  imports: [RouterLink, RouterLinkActive],
  templateUrl: './navbar.html',
  styleUrl: './navbar.scss',
})
export class Navbar implements OnInit {
  username = signal<string | null>(null);
  role = signal<string | null>(null);

  constructor(private authService: AuthService, private websocketService: WebsocketService, private router: Router,
    private themeService: ThemeService) { }

  ngOnInit(): void {
    this.username.set(this.authService.getUsername());
    this.role.set(this.authService.getRole());
  }

  isAdmin(): boolean {
    return this.role() === 'ADMIN';
  }

  getRoleLabel(): string {
    if (this.role() === 'ADMIN') {
      return 'Administrator';
    }
    if (this.role() === 'VIEWER') {
      return 'Viewer';
    }
    return '';
  }

  isDarkTheme(): boolean {
    return this.themeService.isDark();
  }

  selectTheme(theme: string): void {
    this.themeService.setTheme(theme);
  }

  logout(): void {
    this.authService.logoutOnServer().subscribe({
      next: () => {
        this.finishLogout();
      },
      error: () => {
        this.finishLogout();
      }
    });
  }

  private finishLogout(): void {
    this.authService.logout();
    this.websocketService.disconnect();
    this.router.navigate(['/login']);
  }
}
