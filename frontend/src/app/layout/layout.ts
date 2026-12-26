import { Component, OnInit } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { Navbar } from '../navbar/navbar';
import { WebsocketService } from '../services/websocket.service';

@Component({
  selector: 'app-layout',
  imports: [RouterOutlet, Navbar],
  templateUrl: './layout.html',
  styleUrl: './layout.scss',
})
export class Layout implements OnInit {
  constructor(private websocketService: WebsocketService) { }

  ngOnInit(): void {
    this.websocketService.connect();
  }
}